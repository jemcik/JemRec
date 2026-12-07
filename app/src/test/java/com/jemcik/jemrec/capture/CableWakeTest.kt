package com.jemcik.jemrec.capture

import android.content.Intent
import android.os.SystemClock
import androidx.work.WorkInfo
import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.recorder.CableWatch
import com.jemcik.jemrec.recorder.DaemonLauncher
import com.jemcik.jemrec.recorder.DebugSwitchesOff
import com.jemcik.jemrec.recorder.RecorderSwitch
import kotlinx.coroutines.Job
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * The recorder's CABLE wake (CallMonitorService, then CableWatch.watch), with
 * a recorder that answers (FakeRecorder): one that stays up through the
 * watch, and one that goes and is back for the first try at bringing it back.
 * The watch that cannot bring it back is in CallMonitorServiceTest. And what
 * the watch hands the tick that tells a freeze (CableWatch.ticking, proved
 * alone in CableWatchTest): where its gap starts, whose job keeps JemRec
 * awake, and the recorder's answer - on Robolectric's clock, moved on by
 * hand as a freeze moves the clock since boot.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class CableWakeTest {

    private val context = RuntimeEnvironment.getApplication()
    private lateinit var controller: ServiceController<CallMonitorService>
    private lateinit var work: HeldWork
    private var recorder: FakeRecorder? = null

    @Before fun aPhoneSetUpWithJemRecOn() {
        ShadowLog.clear()
        TestPhone.switchesOn(context)
        TestPhone.offWifi(context)
        DebugSwitchesOff.forget(context)
        RecorderSwitch.set(context, true)
        TestPhone.setUp(context)
        TestPhone.clearReviveLog(context)
        DaemonLauncher.launchedAtBootMs = 0
        work = HeldWork(context)
        serviceWork = ServiceWork.install()
        controller = Robolectric.buildService(CallMonitorService::class.java).create()
    }

    /** What the services this test made still run: ended before the next. */
    private lateinit var serviceWork: ServiceWork

    @After fun closeAll() {
        try {
            serviceWork.end { controller.destroy() }
        } finally {
            try {
                recorder?.close()
                work.close()
            } finally {
                DaemonLauncher.launchedAtBootMs = 0
            }
        }
    }

    /** As the recorder wakes the service (Wakes.wake), the token with it. */
    private fun unplugged() {
        val intent = Intent("com.jemcik.jemrec.CABLE")
            .setClassName(context, "com.jemcik.jemrec.capture.CallMonitorService")
            .putExtra("recfile", "")
            .putExtra("incoming", false)
            .putExtra("token", CaptureDaemon.token(context))
            .putExtra("cable", "unplugged")
        controller.get().onStartCommand(intent, 0, 1)
    }

    /** Polled every 10 ms; with [clock], Android's clock moved on with it -
     *  Robolectric's SystemClock stands still otherwise, and the watch times
     *  its window by it. */
    private fun eventually(what: String, seconds: Long = 20, clock: Boolean = false, done: () -> Boolean) {
        val deadline = System.nanoTime() + seconds * 1_000_000_000L
        while (!done()) {
            if (System.nanoTime() > deadline) fail("never happened: $what")
            Thread.sleep(10)
            if (clock) ShadowSystemClock.advanceBy(Duration.ofMillis(10))
        }
    }

    private fun logs() = ShadowLog.getLogsForTag("JemRec").map { it.msg }

    private fun cableWatch(): Job? =
        CallMonitorService::class.java.getDeclaredField("cableWatch").apply { isAccessible = true }.get(controller.get()) as Job?

    private val stopped get() = shadowOf(controller.get()).isStoppedBySelf

    private fun noted() = Prefs.of(context).contains("cable_stopped_adbd")

    @Test fun aRecorderThatStaysUpIsWatchedForTheWindowAndLeft() {
        recorder = FakeRecorder(context)
        val from = System.nanoTime()

        unplugged()
        eventually("the watch's end", clock = true) { cableWatch()?.isCompleted == true }

        // A look every half second for the eight seconds, then nothing to do.
        assertTrue((System.nanoTime() - from) / 1_000_000 >= CableWatch.WATCH_MS)
        assertTrue("cable: the recorder is unaffected" in logs())
        val log = TestPhone.reviveLog(context)
        assertEquals("cable: unplugged; watching", log[1])
        assertTrue(log.drop(2).all { it.startsWith("cable: ") && it.endsWith(" recorder up") })
        assertFalse(noted())
        assertTrue(recorder!!.heard.all { it.key == "P" })
        eventually("the service's stand-down") { stopped }
    }

    @Test fun aRecorderThatStaysGoneIsLeftToTheKeepAliveAndTheWifiWatch() {
        // Off Wi-Fi: three tries, each "not on Wi-Fi", three seconds apart.
        unplugged()
        eventually("the watch's end", seconds = 40) { cableWatch()?.isCompleted == true }

        val log = TestPhone.reviveLog(context)
        assertEquals(listOf("cable: attempt 1", "cable: attempt 2", "cable: attempt 3"), log.filter { it.startsWith("cable: attempt") })
        assertEquals("cable: not back after 3 attempts; keep-alive", log.last())
        // The same hand-over as the USB watch's: the Wi-Fi watch, off Wi-Fi,
        // and a kick; nothing else.
        assertEquals(1, TestPhone.wifiWatches(context).size)
        assertEquals(mapOf("for_wifi" to false), work.inputOf(work.unique(HeldWork.NOW).single().id))
        (HeldWork.ALL - HeldWork.NOW).forEach {
            assertEquals(it, emptyList<WorkInfo>(), work.unique(it))
        }
        // The note stays for the next revive on Wi-Fi.
        assertTrue(noted())
    }

    @Test fun aRecorderThatGoesIsBroughtBackByTheFirstTry() {
        unplugged()
        // Gone at the first look; back - started over adbd, say - as the
        // first try's revive looks for it.
        eventually("the first try") { "cable: attempt 1" in TestPhone.reviveLog(context) }
        assertTrue("the note is written before the revive", noted())
        recorder = FakeRecorder(context)
        eventually("the watch's end") { cableWatch()?.isCompleted == true }

        val log = TestPhone.reviveLog(context)
        assertTrue(log.any { it.startsWith("cable: back (attempt 1, ") })
        assertEquals("revive: recorder up (connect NONE)", log[log.indexOfFirst { it.startsWith("cable: back") } - 1])
        assertTrue(logs().any { it.startsWith("cable: the recorder is back (attempt 1, ") })
        // Up, so the note goes with the revive.
        assertFalse(noted())
        eventually("the service's stand-down") { stopped }
    }

    private fun revived() = TestPhone.reviveLog(context)

    private fun clockOn(seconds: Long) = ShadowSystemClock.advanceBy(Duration.ofSeconds(seconds))

    /** The first try at bringing the recorder back over, off Wi-Fi, three
     *  seconds before the second: the time a freeze is made in here. */
    private fun firstTryOver() =
        eventually("the first try's end") { revived().count { it == "revive: not on Wi-Fi" } == 1 }

    private fun between(log: List<String>) = log.filter { it.contains("between two reads") }

    /** A freeze between the last look that found the recorder up and the one
     *  that found it gone is read from that look - not from the watch's start,
     *  nor from the look that found it gone (1.14's third review of fixes,
     *  A L3): looks at 0 and 5 s, then 61 s of nothing and the recorder
     *  gone. */
    @Test fun aFreezeBeforeTheRecorderIsFoundGoneIsReadFromTheLastLookUp() {
        recorder = FakeRecorder(context)
        unplugged()
        eventually("the first look") { "cable: 0 ms in, recorder up" in revived() }
        clockOn(5)
        eventually("the look 5 s in") { "cable: 5000 ms in, recorder up" in revived() }
        // At the next look's ping, whatever the threads do: the clock moved,
        // the recorder gone, and this ping left unanswered past its read's
        // 3 s - the last look up is the one 5 s in (1.14's fourth review of
        // fixes, A n5).
        recorder!!.stall = {
            if (it == "P") {
                clockOn(61)
                recorder!!.close()
                Thread.sleep(4_000)
            }
        }
        eventually("the watch's end", seconds = 40) { cableWatch()?.isCompleted == true }

        val log = revived()
        assertTrue(log.toString(), log.any { it.endsWith(" recorder gone") })
        assertEquals(listOf("cable: held back 61000 ms between two reads"), between(log))
        assertTrue(logs().any { it.startsWith("cable: 61 s went by between two reads of the clock; the phone held JemRec back") })
    }

    /** The same freeze, between two looks - in the half second the watch
     *  waits between them, where it spends nearly all its time - read from
     *  the look before it: a look that took its own start as the last look
     *  up would read the gap from after the freeze, and tell nothing (1.14's
     *  fifth review of fixes, A L2). Placed by the recorder, 200 ms after a
     *  look's answer: the look's note and its time are written by then, and
     *  the next look is 300 ms off. */
    @Test fun aFreezeBetweenTwoLooksIsReadFromTheLookBefore() {
        recorder = FakeRecorder(context)
        unplugged()
        eventually("the first look") { "cable: 0 ms in, recorder up" in revived() }
        clockOn(5)
        eventually("the look 5 s in") { "cable: 5000 ms in, recorder up" in revived() }
        val armed = AtomicBoolean(true)
        val was = recorder!!.after
        recorder!!.after = {
            was(it)
            if (it == "P" && armed.getAndSet(false)) {
                thread {
                    Thread.sleep(200)
                    recorder!!.close()
                    clockOn(61)
                }
            }
        }
        eventually("the watch's end", seconds = 40) { cableWatch()?.isCompleted == true }

        val log = revived()
        assertTrue(log.toString(), "cable: 66000 ms in, recorder gone" in log)
        assertEquals(listOf("cable: held back 61000 ms between two reads"), between(log))
    }

    /** A freeze mid-restart, the service up: told. The twin of the next test,
     *  which proves the same gap is read there too. */
    @Test fun aFreezeMidRestartIsToldWhileTheServiceIsUp() {
        unplugged()
        firstTryOver()
        clockOn(61)
        eventually("the watch's end", seconds = 40) { cableWatch()?.isCompleted == true }

        assertEquals(listOf("cable: held back 61000 ms between two reads"), between(revived()))
    }

    /** The same gap, read once the service is gone - its job, which kept the
     *  phone awake, cancelled: not told, for the clock since boot cannot
     *  tell it from sleep (CableWatch.keptAwake; 1.14's second review of
     *  fixes, L1). The restart runs on to its end all the same. */
    @Test fun aGapReadOnceTheServiceIsGoneIsNotTold() {
        unplugged()
        firstTryOver()
        controller.destroy()
        clockOn(61)
        eventually("the watch's end", seconds = 40) { cableWatch()?.isCompleted == true }

        assertTrue(revived().toString(), "cable: not back after 3 attempts; keep-alive" in revived())
        assertEquals(emptyList<String>(), between(revived()))
        // closeAll's.
        controller = Robolectric.buildService(CallMonitorService::class.java).create()
    }

    /** A freeze through which the recorder ran - started before it, in the
     *  restart's tail - is not told: only JemRec starts the recorder, so one
     *  that answers when JemRec runs again, and was not started since, was
     *  up through it (1.14's third review of fixes, B n5). Brought back by
     *  the next try. */
    @Test fun aFreezeTheRecorderRanThroughIsNotTold() {
        unplugged()
        firstTryOver()
        recorder = FakeRecorder(context)
        clockOn(61)
        eventually("the watch's end", seconds = 40) { cableWatch()?.isCompleted == true }

        val log = revived()
        assertEquals(listOf("cable: 61000 ms between two reads, the recorder up"), between(log))
        assertTrue(log.any { it.startsWith("cable: back (attempt 2, ") })
        assertTrue(logs().none { it.contains("held JemRec back") })
        assertTrue(log.toString(), log.none { it.endsWith(" ms in all") })
    }

    /** A recorder that answers when JemRec runs again, but was started
     *  inside the gap - by a revive that ran on at the thaw before the tick,
     *  say: the restart was held back until then, told (1.14's fourth review
     *  of fixes, A L3). Started 30 s into the 61 s. */
    @Test fun aFreezeTheRecorderCameUpInsideIsTold() {
        unplugged()
        firstTryOver()
        recorder = FakeRecorder(context)
        DaemonLauncher.launchedAtBootMs = SystemClock.elapsedRealtime() + 30_000
        clockOn(61)
        eventually("the watch's end", seconds = 40) { cableWatch()?.isCompleted == true }

        val log = revived()
        assertEquals(listOf("cable: held back 61000 ms between two reads"), between(log))
        assertTrue(logs().any { it.startsWith("cable: 61 s went by between two reads of the clock; the phone held JemRec back") })
        assertTrue(log.toString(), log.any { it.startsWith("cable: back (attempt 2, ") })
    }

    /** A freeze told, then one the recorder ran through - the restart done
     *  before it - then back: the first warning keeps its own time, and the
     *  update does not count the second gap as held back (1.14's fourth
     *  review of fixes, A L2). */
    @Test fun aFreezeTheRecorderRanThroughEndsTheHoldBackBeforeIt() {
        unplugged()
        firstTryOver()
        clockOn(61)
        eventually("the freeze told") { "cable: held back 61000 ms between two reads" in revived() }
        recorder = FakeRecorder(context)
        clockOn(600)
        eventually("the watch's end", seconds = 40) { cableWatch()?.isCompleted == true }

        val log = revived()
        assertEquals(
            listOf("cable: held back 61000 ms between two reads", "cable: 600000 ms between two reads, the recorder up"),
            between(log),
        )
        assertTrue(log.toString(), log.any { it.startsWith("cable: back (attempt ") })
        assertTrue(log.toString(), log.none { it.endsWith(" ms in all") })
    }

    /** A restart held back, then brought back: the warning updated with the
     *  whole time, from the cable. */
    @Test fun aRestartHeldBackIsToldItsWholeTimeOnceBack() {
        unplugged()
        firstTryOver()
        clockOn(61)
        eventually("the freeze told") { "cable: held back 61000 ms between two reads" in revived() }
        recorder = FakeRecorder(context)
        eventually("the watch's end", seconds = 40) { cableWatch()?.isCompleted == true }

        assertTrue(revived().toString(), "cable: held back, 61000 ms in all" in revived())
    }

    /** The same, the service gone before the recorder is back: the time from
     *  there on may be sleep, so the freeze's own warning stands with its
     *  time (1.14's third review of fixes, A L2). */
    @Test fun aRestartBackOnlyAfterTheServiceIsGoneKeepsTheFreezesOwnTime() {
        unplugged()
        firstTryOver()
        clockOn(61)
        eventually("the freeze told") { "cable: held back 61000 ms between two reads" in revived() }
        controller.destroy()
        clockOn(600)
        recorder = FakeRecorder(context)
        // The watch's own end, not its "back": the update would follow it.
        eventually("the watch's end", seconds = 40) { cableWatch()?.isCompleted == true }

        val log = revived()
        assertTrue(log.toString(), log.any { it.startsWith("cable: back (attempt ") })
        assertEquals(listOf("cable: held back 61000 ms between two reads"), between(log))
        assertTrue(log.toString(), log.none { it.endsWith(" ms in all") })
        // closeAll's.
        controller = Robolectric.buildService(CallMonitorService::class.java).create()
    }
}
