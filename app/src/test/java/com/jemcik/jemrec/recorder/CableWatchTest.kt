package com.jemcik.jemrec.recorder

import com.jemcik.jemrec.adb.AdbTransport
import com.jemcik.jemrec.adb.AdbdCheck
import com.jemcik.jemrec.adb.LoopbackProbe
import com.jemcik.jemrec.adb.WirelessConnect
import com.jemcik.jemrec.capture.CaptureDaemon
import com.jemcik.jemrec.capture.CaptureDaemon.WirelessStep
import com.jemcik.jemrec.recorder.CableWatch.Step
import com.jemcik.jemrec.system.AdbdState
import com.jemcik.jemrec.system.GlobalSettings.Reading
import com.jemcik.jemrec.system.SystemProperty
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.EmptyCoroutineContext

/** What the app does after the daemon says a USB cable went in or came out.
 *  The test scheduler's clock (`currentTime`, `advanceTimeBy`) is
 *  kotlinx-coroutines-test's experimental API. */
@OptIn(ExperimentalCoroutinesApi::class)
class CableWatchTest {

    @Test fun aCableNotesAStoppedAdbdAlwaysAUsbStateOnlyWhereItReadsStopped() {
        // The cable's own watch, as before 1.6, without reading adbd at all.
        assertTrue(CableWatch.notesStoppedAdbd(Trigger.CABLE) { error("not read for a cable") })
        // A USB state's run: the Honor's charging only, adbd stopped for good.
        assertTrue(CableWatch.notesStoppedAdbd(Trigger.USB_STATE) { AdbdState.State.STOPPED })
        // Restarted by init (the S23, the emulators), or unreadable: no note,
        // and no note at a boot's USB_STATE where adbd runs.
        assertFalse(CableWatch.notesStoppedAdbd(Trigger.USB_STATE) { AdbdState.State.RUNNING })
        assertFalse(CableWatch.notesStoppedAdbd(Trigger.USB_STATE) { AdbdState.State.UNKNOWN })
    }

    @Test fun aUsbStatesRunWatchesThreeSecondsACablesEight() {
        assertEquals(CableWatch.WATCH_MS, CableWatch.windowFor(Trigger.CABLE))
        assertEquals(CableWatch.STATE_WATCH_MS, CableWatch.windowFor(Trigger.USB_STATE))
        assertEquals(Step.WAIT, CableWatch.next(sinceMs = 2_999, recorderUp = true, windowMs = CableWatch.STATE_WATCH_MS))
        assertEquals(Step.DONE, CableWatch.next(sinceMs = 3_000, recorderUp = true, windowMs = CableWatch.STATE_WATCH_MS))
        // Long enough for the emulators' second kill, the old configuration
        // set again 1.1 s after the first, with room; the run's quota spent
        // where nothing died is the rest (review round 1, L5).
        assertTrue(CableWatch.STATE_WATCH_MS >= 2 * 1_100)
        assertTrue(CableWatch.STATE_WATCH_MS < CableWatch.WATCH_MS)
    }

    @Test fun aRecorderThatGoesIsBroughtBackAtOnce() {
        assertEquals(Step.REVIVE, CableWatch.next(sinceMs = 0, recorderUp = false))
        // The Honor: the kill lands about three seconds after the cable.
        assertEquals(Step.REVIVE, CableWatch.next(sinceMs = 1_500, recorderUp = false))
        // Even at the very end of the watch.
        assertEquals(Step.REVIVE, CableWatch.next(sinceMs = CableWatch.WATCH_MS, recorderUp = false))
    }

    @Test fun aRecorderThatStaysUpIsWatchedForTheWholeWindowThenLeft() {
        assertEquals(Step.WAIT, CableWatch.next(sinceMs = 0, recorderUp = true))
        assertEquals(Step.WAIT, CableWatch.next(sinceMs = CableWatch.WATCH_MS - 1, recorderUp = true))
        assertEquals(Step.DONE, CableWatch.next(sinceMs = CableWatch.WATCH_MS, recorderUp = true))
    }

    @Test fun theWindowCoversTheKillAndEndsBeforeAndroidShowsTheNotification() {
        // Kill measured 2.8 s after the cable on the Honor; the daemon reads
        // the port once a second, so the app hears of it up to a second late.
        assertTrue(CableWatch.WATCH_MS >= 2 * 3_000)
        // A foreground service's notification waits ten seconds (Android 12+).
        assertTrue(CableWatch.WATCH_MS + CableWatch.CHECK_MS < 10_000)
    }

    /** The wake lock's backstop against every attempt at its slowest - the
     *  watch lets go when it ends, and the warning is the tick's (1.14's
     *  review of round 2's fixes, L3), which tells nothing past it
     *  (keptAwake). Every branch of Revive.steps a cable's restart can take,
     *  each counted (1.14's second review of fixes, L1). An upper bound,
     *  not each step once: the port change, which runs once a watch at
     *  most, and the switch cycle, at most twice, are counted in every
     *  attempt - a margin of about half an hour over what the sum leaves
     *  out: the start past its 30 s, each pass's opening look, the
     *  recorder's other commands after a start, a second watch's revives on
     *  the same lock (1.14's third review of fixes, A n1). */
    @Test fun thePhoneIsKeptAwakeForTheWholeWatchAndEveryAttempt() {
        // libadb's connect on one port, to its timeout.
        val libadb = AdbTransport.CONNECT_TIMEOUT_S * 1_000L
        // The same, as connectTrying makes it: quick failures tried again,
        // the last one slow.
        val trying = (AdbTransport.CONNECT_TRIES - 1) * (AdbTransport.QUICK_FAILURE_MS + AdbTransport.AGAIN_MS) + libadb
        // A plain connect on one port and its proof (AdbTransport.connect).
        val plain = libadb + AdbTransport.PROOF_MS
        // The classic ports every connect dials after Wireless debugging's:
        // each one adbd's properties name, at most these two - none on a
        // phone with no port set (PortChange.classicPorts).
        val classicPorts = PortChange.classicPorts(
            configured = StartWithoutWifi.PortReading.Unknown,
            own = 61_000,
            asked = true,
            legacy = true,
            defaultPort = true,
        ).size
        assertEquals(2, classicPorts)
        val classic = classicPorts * (trying + AdbTransport.PROOF_MS)
        // One connect: the look, the probe that ends it, the tries, the
        // proof - and two other apps' ports passed over first (1.14) - then
        // the classic ports.
        val connect = Revive.CONNECT_MS + LoopbackProbe.BUDGET_MS + trying + AdbTransport.PROOF_MS +
            (WirelessConnect.MAX_PORTS - 1) *
            (WirelessConnect.FURTHER_LOOK_MS + LoopbackProbe.BUDGET_MS + trying + AdbTransport.PROOF_MS) +
            classic
        // One that finds nothing: the look and its probe, then the classic
        // ports.
        val notFound = Revive.CONNECT_MS + LoopbackProbe.BUDGET_MS + classic
        // Wireless debugging off, a second, on, and adbd's settling.
        val cycle = 1_000L + Revive.ADBD_SETTLE_MS
        // The start itself - pushing, spawning, pinging: allow 30 s, each
        // start.
        val start = 30_000L
        val confirmed = 5 * 600L + 5 * 600L
        // Where the phone hides Wireless debugging (Android 17 QPR2): the
        // look for its server, both looks in one budget (ServerLook), and,
        // started while off, the recorder asked for its off
        // (DebugSwitchesOff.afterRecorderStarted): a connect and a 10 s read.
        val server = LoopbackProbe.BUDGET_MS + AdbdCheck.CONNECT_MS + AdbdCheck.ANSWER_MS
        val hiddenOff = 11_500L
        // adbd waited for, nothing found, the switch cycled, a second
        // connect, the start, and the guard after the off
        // (Revive.askWirelessOff).
        val firstPass = Revive.ADBD_START_MS + server + notFound + cycle + connect + start + hiddenOff +
            Revive.OFF_GUARD_MS + Revive.OFF_ADBD_SETTLE_MS + confirmed
        // The off took the recorder: switched on, connected, started again.
        val again = server + Revive.ADBD_SETTLE_MS + connect + start + hiddenOff
        // A port change: adbd restarted, waited for, connected on the port
        // three times, then switched on and the connect three times
        // (PortChange.changePort).
        val portChange = PortChange.ADBD_RESTART_MS + Revive.ADBD_SETTLE_MS + Revive.ADBD_SETTLE_MS +
            PortChange.PORT_RECONNECTS * plain + (PortChange.PORT_RECONNECTS - 1) * 1_000L +
            Revive.ADBD_SETTLE_MS + PortChange.PORT_RECONNECTS * connect
        val attempt = firstPass + again + portChange
        // A revive ahead of the watch's - the keep-alive's - holds Revive's
        // lock for one attempt's worth before the first.
        val lockWait = attempt
        val worst = CableWatch.WATCH_MS + confirmed + lockWait +
            CableWatch.ATTEMPTS * attempt + (CableWatch.ATTEMPTS - 1) * CableWatch.RETRY_MS
        assertTrue("$worst ms of work, ${CableWatch.AWAKE_MS} ms awake", CableWatch.AWAKE_MS >= worst)
        // The KDoc's "just under 75 minutes".
        assertEquals(75L, (worst + 30_000) / 60_000)
    }

    @Test fun aCableThatStoppedAdbdHasWirelessDebuggingSwitchedOffAndOn() {
        // On the Honor it read 1 with adbd stopped; only off-and-on started it.
        assertEquals(WirelessStep.CYCLE, CaptureDaemon.wirelessDebuggingStep(cableStoppedAdbd = true, wireless = Reading.ON, onWifi = true))
        assertEquals(WirelessStep.CYCLE, CaptureDaemon.wirelessDebuggingStep(cableStoppedAdbd = true, wireless = Reading.OFF, onWifi = true))
        // Off Wi-Fi too, on Start without Wi-Fi's port: the switch going on
        // is what has Android start adbd, Wi-Fi or not.
        assertEquals(WirelessStep.CYCLE, CaptureDaemon.wirelessDebuggingStep(cableStoppedAdbd = true, wireless = Reading.ON, onWifi = false))
    }

    @Test fun otherwiseWirelessDebuggingIsOnlyTurnedOnWhenOff() {
        // Off: a reboot leaves it so on some phones.
        assertEquals(WirelessStep.TURN_ON, CaptureDaemon.wirelessDebuggingStep(cableStoppedAdbd = false, wireless = Reading.OFF, onWifi = true))
        // On, with nothing advertised, may be a Wi-Fi Android has not allowed:
        // switching it again would put Android's question up unasked.
        assertEquals(WirelessStep.LEAVE, CaptureDaemon.wirelessDebuggingStep(cableStoppedAdbd = false, wireless = Reading.ON, onWifi = true))
        // Off where Android refused it on this Wi-Fi: Android 12 keeps it off
        // after Cancel, and switching it on again asked again at every revive
        // (the 12 AVD, 2026-10-28) - left to the Allow this Wi-Fi button.
        assertEquals(
            WirelessStep.LEAVE,
            CaptureDaemon.wirelessDebuggingStep(cableStoppedAdbd = false, wireless = Reading.OFF, onWifi = true, refused = true),
        )
        // A cable's stopped adbd is still started: there is nothing else to.
        assertEquals(
            WirelessStep.CYCLE,
            CaptureDaemon.wirelessDebuggingStep(cableStoppedAdbd = true, wireless = Reading.OFF, onWifi = true, refused = true),
        )
    }

    @Test fun offWifiWirelessDebuggingIsNotTurnedOnForNothing() {
        // On the port, there is no Wi-Fi for it to come on over.
        assertEquals(WirelessStep.LEAVE, CaptureDaemon.wirelessDebuggingStep(cableStoppedAdbd = false, wireless = Reading.OFF, onWifi = false))
    }

    @Test fun aGapUnderAMinuteWasNotHeldBack() {
        // Measured on the Honor on "Manage manually": a whole restart took 12
        // to 16 seconds - and nothing of a restart is one gap.
        assertFalse(CableWatch.frozen(16_000))
        assertFalse(CableWatch.frozen(CableWatch.FROZEN_MS - 1))
    }

    /** Kept awake while the watch's owner runs and the backstop lasts:
     *  after either, a gap may be the phone asleep (1.14's second review
     *  of fixes, L1). */
    @Test fun aGapIsReadOnlyWhileJemRecIsKeptAwake() {
        val owner = Job()
        assertTrue(CableWatch.keptAwake(owner, 0))
        assertTrue(CableWatch.keptAwake(owner, CableWatch.AWAKE_MS - 1))
        assertFalse(CableWatch.keptAwake(owner, CableWatch.AWAKE_MS))
        // A watch run outside any job (none here) is the service's to end.
        assertTrue(CableWatch.keptAwake(null, 0))
        // The service stopped, or the job stopped by Android.
        owner.cancel()
        assertFalse(CableWatch.keptAwake(owner, 0))
    }

    @Test fun aGapOfAMinuteOrMoreWasHeldBack() {
        // Measured on "Manage automatically": back 8.5 minutes after the cable.
        assertTrue(CableWatch.frozen(510_000))
        assertTrue(CableWatch.frozen(CableWatch.FROZEN_MS))
    }

    /** No read of a watch nothing held back comes near it: a tick is a
     *  second, and the first read after the last look half a second, a
     *  confirmed check and, for a USB state, the two reads of adbd's state
     *  that decide the cable's note (notesStoppedAdbd: init.svc.adbd and
     *  init.svc.zygote, each cut at its timeout; 1.14's third review of
     *  fixes, A n1). */
    @Test fun noTickOrLookOfAWatchNotHeldBackReachesIt() {
        assertTrue(CableWatch.TICK_MS * 10 < CableWatch.FROZEN_MS)
        assertTrue(CableWatch.CHECK_MS + 5 * 600L + 5 * 600L + 2 * SystemProperty.GETPROP_MS < CableWatch.FROZEN_MS / 4)
    }

    /** A freeze: the clock since boot runs on while nothing of JemRec does -
     *  here the test's clock jumps two minutes between two ticks. Told once,
     *  as the tick runs again, with the gap. */
    @Test fun aFreezeMidRestartIsToldTheMomentTheTickRunsAgain() = runTest {
        var jumped = 0L
        val gaps = mutableListOf<Long>()
        val back = CableWatch.ticking(
            since = 0,
            awake = { true },
            onFrozen = { gaps += it },
            now = { testScheduler.currentTime + jumped },
            ticker = EmptyCoroutineContext,
        ) {
            delay(3_500)
            jumped = 120_000
            delay(3_000)
            true
        }
        assertTrue(back)
        assertEquals(listOf(121_000L), gaps)
    }

    /** A freeze that ends as the restart does: the work's end comes first,
     *  the tick's read, due at that moment, is cancelled unread - the read
     *  after the tick tells it (1.14's second review of fixes, L2). */
    @Test fun aFreezeTheRestartsEndCutShortIsToldAllTheSame() = runTest {
        var jumped = 0L
        val gaps = mutableListOf<Long>()
        CableWatch.ticking(
            since = 0,
            awake = { true },
            onFrozen = { gaps += it },
            now = { testScheduler.currentTime + jumped },
            ticker = EmptyCoroutineContext,
        ) {
            delay(3_500)
            jumped = 120_000
        }
        assertEquals(listOf(120_500L), gaps)
    }

    /** A freeze between the watch's last look and the restart's first read:
     *  read from the look, at once (1.14's second review of fixes, L2). */
    @Test fun aFreezeBeforeTheRestartIsToldAtItsFirstRead() = runTest {
        val gaps = mutableListOf<Long>()
        CableWatch.ticking(
            since = -61_000,
            awake = { true },
            onFrozen = { gaps += it },
            now = { testScheduler.currentTime },
            ticker = EmptyCoroutineContext,
        ) {
            delay(2_000)
        }
        assertEquals(listOf(61_000L), gaps)
    }

    /** The owner let the watch go during a gap - the service stopped - and
     *  the phone may have slept the rest of it: not told (1.14's second
     *  review of fixes, L1). */
    @Test fun aGapReadOnceJemRecIsNoLongerKeptAwakeIsNotTold() = runTest {
        var jumped = 0L
        val owner = Job()
        val gaps = mutableListOf<Long>()
        CableWatch.ticking(
            since = 0,
            awake = { CableWatch.keptAwake(owner, testScheduler.currentTime) },
            onFrozen = { gaps += it },
            now = { testScheduler.currentTime + jumped },
            ticker = EmptyCoroutineContext,
        ) {
            delay(3_500)
            owner.cancel()
            jumped = 120_000
            delay(3_000)
        }
        assertEquals(emptyList<Long>(), gaps)
    }

    /** A restart slow at every step, nothing held back - about as long as
     *  the wake lock lasts: never told, however long (L3: a sum of timeouts
     *  called this held back past 160 s). */
    @Test fun aRestartSlowAtEveryStepIsNeverHeldBack() = runTest {
        val gaps = mutableListOf<Long>()
        CableWatch.ticking(
            since = 0,
            awake = { true },
            onFrozen = { gaps += it },
            now = { testScheduler.currentTime },
            ticker = EmptyCoroutineContext,
        ) {
            delay(CableWatch.AWAKE_MS - 60_000)
        }
        assertEquals(emptyList<Long>(), gaps)
    }

    /** A gap read as the work ends, while its look at the recorder is under
     *  way: told all the same - the look is not cut off by the tick's end,
     *  and the work's end waits for it. Reads at 3 s and 4 s, the clock moved
     *  two minutes between them, the work over 50 ms into the 100 ms look
     *  (1.14's fourth review of fixes, A L1). */
    @Test fun aGapReadAsTheRestartEndsIsToldThoughItsLookIsUnderWay() = runTest {
        var jumped = 0L
        val gaps = mutableListOf<Long>()
        CableWatch.ticking(
            since = 0,
            awake = { true },
            onFrozen = {
                delay(100)
                gaps += it
            },
            now = { testScheduler.currentTime + jumped },
            ticker = EmptyCoroutineContext,
        ) {
            delay(3_500)
            jumped = 120_000
            delay(550)
        }
        assertEquals(listOf(121_000L), gaps)
    }

    /** The recorder ran through a gap where it answers and was not started
     *  after the gap's first two ticks: before them it may have come up
     *  before the freeze did; after them, inside the gap - the restart held
     *  back until then. The ping only for one not started since (1.14's
     *  fourth review of fixes, A L3). */
    @Test fun aRecorderRanThroughAGapOnlyIfStartedBeforeIt() = runTest {
        var asked = 0
        suspend fun ran(launchedAt: Long, answers: Boolean) =
            CableWatch.ranThrough(10_000, { launchedAt > it }) { asked++; answers }
        assertTrue(ran(launchedAt = 0, answers = true))
        assertTrue(ran(launchedAt = 9_000, answers = true))
        assertTrue(ran(launchedAt = 10_000 + 2 * CableWatch.TICK_MS, answers = true))
        assertFalse(ran(launchedAt = 0, answers = false))
        assertEquals(4, asked)
        assertFalse(ran(launchedAt = 10_000 + 2 * CableWatch.TICK_MS + 1, answers = true))
        assertFalse(ran(launchedAt = 70_000, answers = true))
        assertEquals(4, asked)
    }

    /** One comparison for a call's cut and a cable's gap, on either clock:
     *  a recorder started after the time asked, none (0) after no time. */
    @Test fun aRecorderStartedSinceReadsTheClockItIsAskedOn() {
        val wall = DaemonLauncher.launchedAtMs
        val boot = DaemonLauncher.launchedAtBootMs
        try {
            DaemonLauncher.launchedAtMs = 1_000_000
            DaemonLauncher.launchedAtBootMs = 5_000
            assertTrue(DaemonLauncher.startedSince(999_999))
            assertFalse(DaemonLauncher.startedSince(1_000_000))
            assertTrue(DaemonLauncher.startedSince(4_999, sinceBoot = true))
            assertFalse(DaemonLauncher.startedSince(5_000, sinceBoot = true))
            assertFalse(DaemonLauncher.startedSince(6_000, sinceBoot = true))
            DaemonLauncher.launchedAtBootMs = 0
            assertFalse(DaemonLauncher.startedSince(1, sinceBoot = true))
        } finally {
            DaemonLauncher.launchedAtMs = wall
            DaemonLauncher.launchedAtBootMs = boot
        }
    }

    /** The tick ends with the work: ticking returns, and the clock is read
     *  no more. */
    @Test fun theTickEndsWithTheRestart() = runTest {
        var reads = 0
        CableWatch.ticking(
            since = 0,
            awake = { true },
            onFrozen = {},
            now = { reads++; testScheduler.currentTime },
            ticker = EmptyCoroutineContext,
        ) {
            delay(2_500)
        }
        val after = reads
        advanceTimeBy(10_000)
        assertEquals(after, reads)
    }
}
