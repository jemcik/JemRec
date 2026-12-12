package com.jemcik.jemrec.recorder

import com.jemcik.jemrec.recorder.BackgroundKill.Exit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Android's reader throws when a start record was written while being
 *  stamped: the 16 emulator's line, 2026-12-11 (BaseParceledListSlice.java:102). */
private const val GARBLED = "Attempt to invoke interface method 'boolean android.os.IBinder.transact(int, " +
    "android.os.Parcel, android.os.Parcel, int)' on a null object reference"

/**
 * The background-kill decision, off the phone. The rule: the newest exit that
 * was a system kill (REASON_OTHER or REASON_FREEZER) while JemRec was working,
 * and happened after the last one we warned about. Android's clean-up of an
 * idle JemRec is not it, nor is anything the user did on purpose - Force
 * stop, swipe-away, an app update.
 */
class BackgroundKillTest {

    // ApplicationExitInfo reason codes used in the tests.
    private val OTHER = BackgroundKill.REASON_OTHER      // 13: vendor power-manager kill
    private val FREEZER = BackgroundKill.REASON_FREEZER  // 14
    private val USER_REQUESTED = 10                      // Force stop / swipe-away
    private val CRASH = 4
    private val PACKAGE_UPDATED = 16

    // Importance when the process ended: the Honor's harmful kill was at 125,
    // a foreground service; Android's clean-up of idle apps is at 400.
    private val WORKING = 125
    private val IDLE = BackgroundKill.IMPORTANCE_CACHED

    @Test fun aSystemKillAfterTheLastWarningIsReported() {
        val exits = listOf(Exit(OTHER, 1_000, WORKING))
        assertEquals(1_000L, BackgroundKill.systemKill(exits, sinceMs = 0)?.timestampMs)
    }

    @Test fun aKillAtOrBeforeTheLastWarningIsNot() {
        val exits = listOf(Exit(OTHER, 1_000, WORKING))
        assertNull(BackgroundKill.systemKill(exits, sinceMs = 1_000))
        assertNull(BackgroundKill.systemKill(exits, sinceMs = 2_000))
    }

    @Test fun theUsersOwnActionsAreNotBackgroundKills() {
        val exits = listOf(
            Exit(USER_REQUESTED, 1_000, WORKING),  // Force stop / swipe
            Exit(CRASH, 1_100, WORKING),
            Exit(PACKAGE_UPDATED, 1_200, WORKING), // an app update
        )
        assertNull(BackgroundKill.systemKill(exits, sinceMs = 0))
    }

    /** 1.4's Honor reinstall: an update while a recording played, filed as
     *  reason 13 at a foreground service's importance (a restart on its way,
     *  AOSP's invalid start over the update's record). Within a minute of
     *  JemRec's update, either side, it is the update's - the daemon's wake
     *  too; a kill before that minute, not yet told, still is one. */
    @Test fun anExitAtJemRecsOwnUpdateIsNotAKill() {
        val update = 1_000_000L
        for (at in listOf(update - BackgroundKill.UPDATE_MS, update, update + BackgroundKill.UPDATE_MS)) {
            val exits = listOf(Exit(OTHER, at, WORKING))
            assertNull(BackgroundKill.systemKill(exits, sinceMs = 0, updatedMs = update))
            assertNull(BackgroundKill.systemKill(exits, sinceMs = 0, vouched = true, updatedMs = update))
            assertNull(BackgroundKill.systemKill(exits, sinceMs = 0, leftStopped = true, updatedMs = update))
        }
        val earlier = Exit(OTHER, update - BackgroundKill.UPDATE_MS - 1, WORKING)
        assertEquals(earlier, BackgroundKill.systemKill(listOf(earlier, Exit(OTHER, update + 5_000, WORKING)), sinceMs = 0, updatedMs = update))
        // An update time not read changes nothing.
        assertEquals(update, BackgroundKill.systemKill(listOf(Exit(OTHER, update, WORKING)), sinceMs = 0, updatedMs = null)?.timestampMs)
    }

    /** The next look counts from past the kill told and past the update's
     *  exit, told or not: Android keeps that record across the next update,
     *  when it is a minute from no update (1.14's review round 1). */
    @Test fun theNextLookCountsPastTheUpdatesExit() {
        val update = 1_000_000L
        val atIt = Exit(OTHER, update + 5_000, WORKING)
        assertEquals(atIt.timestampMs, BackgroundKill.countedTo(listOf(atIt), sinceMs = 0, kill = null, updatedMs = update))
        val kill = Exit(OTHER, update - 120_000, WORKING)
        assertEquals(atIt.timestampMs, BackgroundKill.countedTo(listOf(kill, atIt), sinceMs = 0, kill = kill, updatedMs = update))
        val later = Exit(OTHER, update + 600_000, WORKING)
        assertEquals(later.timestampMs, BackgroundKill.countedTo(listOf(atIt, later), sinceMs = 0, kill = later, updatedMs = update))
        // Nothing new: where it was. One already counted from stays behind.
        assertEquals(50L, BackgroundKill.countedTo(listOf(Exit(OTHER, 40, IDLE)), sinceMs = 50, kill = null, updatedMs = update))
        assertEquals(update + 9_000, BackgroundKill.countedTo(listOf(atIt), sinceMs = update + 9_000, kill = null, updatedMs = update))
        assertEquals(0L, BackgroundKill.countedTo(listOf(atIt), sinceMs = 0, kill = null, updatedMs = null))
    }

    /** The update's exit, the newest, lends its stopped flag to no older
     *  idle exit. */
    @Test fun anUpdateLeftNewestLendsNothing() {
        val update = 1_000_000L
        val exits = listOf(Exit(OTHER, 1_000, IDLE), Exit(OTHER, update, WORKING))
        assertNull(BackgroundKill.systemKill(exits, sinceMs = 0, leftStopped = true, updatedMs = update))
    }

    @Test fun freezerCountsToo() {
        val exits = listOf(Exit(FREEZER, 500, WORKING))
        assertEquals(500L, BackgroundKill.systemKill(exits, sinceMs = 0)?.timestampMs)
    }

    @Test fun theNewestQualifyingKillWins() {
        val exits = listOf(
            Exit(OTHER, 1_000, WORKING),
            Exit(USER_REQUESTED, 3_000, WORKING), // newer, but not a system kill
            Exit(OTHER, 2_000, WORKING),          // the newest system kill
            Exit(FREEZER, 1_500, WORKING),
        )
        assertEquals(2_000L, BackgroundKill.systemKill(exits, sinceMs = 0)?.timestampMs)
    }

    @Test fun anIdleAppCleanedUpIsNotReported() {
        // Measured on the Honor: 2,015 of 2,062 reason-13 exits were idle
        // apps reclaimed, which costs JemRec nothing.
        assertNull(BackgroundKill.systemKill(listOf(Exit(OTHER, 1_000, IDLE)), sinceMs = 0))
        // Anything busier than idle - a service running - is.
        assertEquals(1_000L, BackgroundKill.systemKill(listOf(Exit(OTHER, 1_000, 300)), sinceMs = 0)?.timestampMs)
    }

    @Test fun anIdleKillBehindIsPassedOverForAnOlderOneWhileWorking() {
        val exits = listOf(Exit(OTHER, 2_000, IDLE), Exit(OTHER, 1_000, WORKING))
        assertEquals(1_000L, BackgroundKill.systemKill(exits, sinceMs = 0)?.timestampMs)
    }

    @Test fun theDaemonsWakeVouchesForAnIdleKill() {
        // The daemon saw that the kill left JemRec stopped, which the app
        // cannot see once it runs: any system kill counts then...
        val idle = listOf(Exit(OTHER, 1_000, IDLE))
        assertEquals(1_000L, BackgroundKill.systemKill(idle, sinceMs = 0, vouched = true)?.timestampMs)
        // ...but never the user's own Force stop.
        assertNull(BackgroundKill.systemKill(listOf(Exit(USER_REQUESTED, 1_000, IDLE)), sinceMs = 0, vouched = true))
    }

    @Test fun anIdleKillThatLeftJemRecStoppedIsReportedOnOpen() {
        // Android 15's start record said this open found JemRec stopped, as
        // the Honor's 14:00 open after the 13:52 kill was marked.
        val idle = listOf(Exit(OTHER, 1_000, IDLE))
        assertEquals(1_000L, BackgroundKill.systemKill(idle, sinceMs = 0, leftStopped = true)?.timestampMs)
        assertNull(BackgroundKill.systemKill(idle, sinceMs = 0, leftStopped = false))
    }

    @Test fun stoppedLendsOnlyToTheNewestExit() {
        // The user's own Force stop came last and left JemRec stopped: the
        // idle kill before it is still routine.
        val exits = listOf(Exit(USER_REQUESTED, 2_000, WORKING), Exit(OTHER, 1_000, IDLE))
        assertNull(BackgroundKill.systemKill(exits, sinceMs = 0, leftStopped = true))
        // Nor does it reach an idle kill older than the newest one.
        val two = listOf(Exit(OTHER, 2_000, IDLE), Exit(OTHER, 1_000, IDLE))
        assertEquals(2_000L, BackgroundKill.systemKill(two, sinceMs = 0, leftStopped = true)?.timestampMs)
        assertNull(BackgroundKill.systemKill(two, sinceMs = 2_000, leftStopped = true))
    }

    // Starts at seconds of uptime; this process started at [now] s of uptime,
    // and SLEPT s later in elapsed time - the Honor's records, 2026-10-25,
    // had slept 4,428 s more than their launch stamps counted.
    private fun start(pid: Int, process: Boolean, stopped: Boolean, launchedS: Double) =
        BackgroundKill.Start(pid, process, stopped, (launchedS * 1e9).toLong())

    private fun stopped(vararg starts: BackgroundKill.Start, myPid: Int = 7, now: Double = 10.2) =
        BackgroundKill.ownStartWasStopped(starts.toList(), myPid, (now * 1e9).toLong(), ((now + SLEPT) * 1e9).toLong())

    @Test fun thisProcessesOwnColdStartDecides() {
        val cold = start(7, process = true, stopped = true, launchedS = 10.0)
        // Opened later in the same process: a warm start on top, never marked.
        val warm = start(7, process = false, stopped = false, launchedS = 20.0)
        assertTrue(stopped(warm, cold, now = 10.1))
    }

    @Test fun aKeptStartWithARecycledPidIsNotThisOne() {
        // An old start, marked, with the pid this process has now (pids wrap
        // within hours on the Honor). This process's own start is newer and
        // was not stopped...
        val old = start(7, process = true, stopped = true, launchedS = 5.0)
        val mine = start(7, process = true, stopped = false, launchedS = 10.0)
        assertFalse(stopped(mine, old))
        // ...or not kept at all, and the newest cold start is another's.
        val other = start(9, process = true, stopped = false, launchedS = 8.0)
        assertFalse(stopped(other, old))
        assertFalse(stopped())
    }

    @Test fun aServiceStartWithItsPidNotFilledInIsThisOne() {
        // The Honor's record of the recorder's wake, 2026-10-25 19:24: pid=0,
        // SERVICE, COLD, wasForceStopped=true - newer than the earlier start
        // that had a pid.
        val earlier = start(30914, process = true, stopped = false, launchedS = 5.0)
        val wake = start(0, process = true, stopped = true, launchedS = 10.0)
        assertTrue(stopped(wake, earlier, myPid = 14111, now = 10.3))
    }

    @Test fun aStartFromABootBeforeIsNotThisOne() {
        // Android 15 after a restart (its AVD, 2026-11-30): the boot before's
        // records first, by their larger stamps - one a stopped cold start
        // with pid 0 - and this boot's cold start, not stopped, last.
        val before = start(0, process = true, stopped = true, launchedS = 1848.1)
        val mine = start(0, process = true, stopped = false, launchedS = 21.9)
        assertFalse(stopped(before, mine, now = 22.2))
        // Opened after a Force stop, this boot's says so.
        assertTrue(stopped(before, mine.copy(wasStopped = true), now = 22.2))
    }

    @Test fun thisStartsRecordNotKeptIsNotGuessed() {
        // Android 15 evicts the smallest stamp from a full list: after a
        // restart, this boot's own. Nothing in the minute before this start.
        val before = start(0, process = true, stopped = true, launchedS = 1848.1)
        val older = start(0, process = true, stopped = true, launchedS = 9.0)
        assertFalse(stopped(before, older, now = 72.0))
    }

    @Test fun theListsOrderDoesNotDecide() {
        // The 17 AVD after a restart: this boot's start first, the boot
        // before's after it with larger stamps; any order gives this one.
        val before = start(15504, process = true, stopped = false, launchedS = 337.1)
        val mine = start(14481, process = true, stopped = true, launchedS = 322.1)
        assertTrue(stopped(mine, before, myPid = 14481, now = 322.2))
        assertTrue(stopped(before, mine, myPid = 14481, now = 322.2))
    }

    @Test fun aServiceStartStampedInElapsedTimeIsFoundToo() {
        // AOSP stamps a service's start on elapsed time (ActiveServices), an
        // activity's on uptime: the wake's stamp near this process's start in
        // elapsed time, an older one in uptime further before.
        val wake = start(0, process = true, stopped = true, launchedS = 10.1 + SLEPT)
        val older = start(0, process = true, stopped = false, launchedS = 9.0)
        assertTrue(stopped(wake, older, now = 10.2))
    }

    @Test fun theLaunchMustComeBeforeTheStart() {
        // A launch after this process started is another's.
        assertFalse(stopped(start(0, process = true, stopped = true, launchedS = 10.3), now = 10.2))
    }

    @Test fun aStartWithNoLaunchStampIsNotGuessed() {
        assertFalse(stopped(BackgroundKill.Start(7, processStart = true, wasStopped = true, launchedNs = null)))
    }

    @Test fun nothingToReportIsNull() {
        assertNull(BackgroundKill.systemKill(emptyList(), sinceMs = 0))
    }

    @Test fun afterAWarningOnlyNewerKillsCountForBothCallers() {
        assertEquals(5_000L, BackgroundKill.countFrom(5_000, fromDaemon = false, nowMs = 9_000_000))
        assertEquals(5_000L, BackgroundKill.countFrom(5_000, fromDaemon = true, nowMs = 9_000_000))
    }

    @Test fun beforeAnyWarningTheOpenTakesABaselineAndTheDaemonCountsTheLastHour() {
        // The open says nothing the first time: a kill from before this
        // version must never be reported as news.
        assertNull(BackgroundKill.countFrom(null, fromDaemon = false, nowMs = 9_000_000))
        // The daemon woke us because it just saw a kill: the last hour counts,
        // an old one re-printed in a new time zone does not.
        assertEquals(9_000_000L - 3_600_000L, BackgroundKill.countFrom(null, fromDaemon = true, nowMs = 9_000_000))
    }

    @Test fun aHoldUpIsToldInWholeMinutesNeverZero() {
        // The Honor's: 8.5 minutes reads as about 9.
        assertEquals(9L, BackgroundKill.heldBackMinutes(510_000))
        // The shortest stall that warns is a minute (CableWatch.FROZEN_MS).
        assertEquals(1L, BackgroundKill.heldBackMinutes(CableWatch.FROZEN_MS))
        assertEquals(1L, BackgroundKill.heldBackMinutes(10_000))
    }

    private companion object {
        const val SLEPT = 4_428.0
    }

    // Android's record reads (readRetried).

    /** A read that throws [failures] times, then gives [value]; counts reads,
     *  pauses and the failures it was told of. The nth failure says which. */
    private class Reads<T>(private var failures: Int, private val value: T) {
        var reads = 0
        val pauses = mutableListOf<Long>()
        val told = mutableListOf<Pair<Int, String?>>()
        fun pause(ms: Long) { pauses += ms }
        fun failed(attempt: Int, e: Throwable) { told += attempt to e.message }
        fun read(): T {
            reads++
            if (failures-- > 0) throw NullPointerException("$GARBLED (read $reads)")
            return value
        }
        fun retried() = BackgroundKill.readRetried("records", ::pause, ::failed, ::read)
    }

    @Test fun aReadThatWorksIsReadOnceWithNoPause() {
        val reads = Reads(failures = 0, value = "records")
        assertEquals("records", reads.retried().getOrNull())
        assertEquals(1, reads.reads)
        assertEquals(emptyList<Long>(), reads.pauses)
        assertEquals(emptyList<Pair<Int, String?>>(), reads.told)
    }

    @Test fun aGarbledReadIsReadAgainAfterAPause() {
        val reads = Reads(failures = 1, value = "records")
        assertEquals("records", reads.retried().getOrNull())
        assertEquals(2, reads.reads)
        assertEquals(listOf(BackgroundKill.READ_PAUSE_MS), reads.pauses)
        // The failure put right is still told, so a log shows it.
        assertEquals(listOf(1 to "$GARBLED (read 1)"), reads.told)
        // Twice running, the third read gives it.
        val twice = Reads(failures = 2, value = "records")
        assertEquals("records", twice.retried().getOrNull())
        assertEquals(3, twice.reads)
        assertEquals(listOf(1, 2), twice.told.map { it.first })
    }

    @Test fun readsThatAllFailGiveTheLastFailure() {
        val reads = Reads(failures = Int.MAX_VALUE, value = "records")
        val result = reads.retried()
        assertTrue(result.exceptionOrNull() is NullPointerException)
        assertEquals("$GARBLED (read ${BackgroundKill.READ_TRIES})", result.exceptionOrNull()?.message)
        assertEquals(BackgroundKill.READ_TRIES, reads.reads)
        assertEquals(List(BackgroundKill.READ_TRIES - 1) { BackgroundKill.READ_PAUSE_MS }, reads.pauses)
        assertEquals((1..BackgroundKill.READ_TRIES).toList(), reads.told.map { it.first })
    }

    @Test fun aPauseInterruptedEndsTheReadsWithTheLastFailure() {
        var reads = 0
        val result = BackgroundKill.readRetried(
            "records",
            pause = { throw InterruptedException() },
            failed = { _, _ -> },
        ) { reads++; throw NullPointerException(GARBLED) }
        // Read (and cleared) first, so a failed assert below leaves no
        // interrupt behind for the next test on this thread.
        val interrupted = Thread.interrupted()
        assertEquals(GARBLED, result.exceptionOrNull()?.message)
        assertEquals(1, reads)
        // The interrupt is kept for whoever runs the thread.
        assertTrue(interrupted)
    }
}
