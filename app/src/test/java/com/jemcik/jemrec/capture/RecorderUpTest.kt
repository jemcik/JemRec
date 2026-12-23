package com.jemcik.jemrec.capture

import android.Manifest
import android.app.NotificationManager
import androidx.work.ListenableWorker.Result
import androidx.work.WorkInfo
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.adb.AdbTransport
import com.jemcik.jemrec.capture.HeldWork.Companion.NOW
import com.jemcik.jemrec.capture.HeldWork.Companion.PERIODIC
import com.jemcik.jemrec.capture.HeldWork.Companion.USB_WATCH
import com.jemcik.jemrec.capture.HeldWork.Companion.WIFI
import com.jemcik.jemrec.recorder.DebugSwitchesOff
import com.jemcik.jemrec.recorder.RecorderHealth
import com.jemcik.jemrec.recorder.RecorderSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A revive, a start, the keep-alive and the USB watch with a recorder that
 * answers (FakeRecorder), as they are today, on a phone set up and off
 * Wi-Fi: what each does when the recorder is up and current, up and out of
 * date, or up and unable to say its build - and what it asks it. Nothing
 * here connects to adbd; ReviveTest has the recorder down.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class RecorderUpTest {

    private val context = RuntimeEnvironment.getApplication()
    private lateinit var work: HeldWork
    private var recorder: FakeRecorder? = null

    @Before fun aPhoneSetUpOffWifiWithJemRecOn() {
        TestPhone.switchesOn(context)
        TestPhone.offWifi(context)
        DebugSwitchesOff.forget(context)
        RecorderSwitch.set(context, true)
        TestPhone.setUp(context)
        TestPhone.clearReviveLog(context)
        work = HeldWork(context)
    }

    @After fun closeAll() {
        recorder?.close()
        work.close()
    }

    private fun up(build: String? = FakeRecorder.bundledBuild(context)) =
        FakeRecorder(context, build).also { recorder = it }

    private fun heard() = recorder!!.heard.map { it.key }

    @Test fun aCurrentRecorderIsLeftAsItIsAndTheNotesOfItsAbsenceGo() = runBlocking {
        val build = FakeRecorder.bundledBuild(context)
        up()
        // A shield drifted off, the recorder-down alert up, a cable's note
        // and a switch-on noted on this connection, from before.
        TestPhone.put(context, TestPhone.USB, 0)
        Prefs.of(context).edit()
            .putLong("recorder_down_since", System.currentTimeMillis() - 3 * 60_000L)
            .putBoolean("cable_stopped_adbd", true)
            .putString("wireless_debugging_switched_on", "noted")
            .apply()
        RecorderHealth.onRevive(context, alive = false, connect = AdbTransport.ConnectOutcome.NONE)
        val alerts = shadowOf(context.getSystemService(NotificationManager::class.java))
        assertNotNull(alerts.getNotification(34))
        TestPhone.clearReviveLog(context)

        assertTrue(CaptureDaemon.revive(context))

        // armShield first, with the recorder up too; one ping, one look at
        // its settings (SettingsSync) - unanswered here, as by a recorder
        // too old for it: nothing judged - and nothing pushed to it, no
        // session closed: it returned at the current check.
        assertEquals(1, TestPhone.get(context, TestPhone.USB))
        assertEquals(listOf("P", "W"), heard())
        assertEquals(
            listOf("revive: start", "revive: recorder answers, build $build", "revive: recorder up (connect NONE)"),
            TestPhone.reviveLog(context),
        )
        // Up is told to RecorderHealth, which clears the alert; the cable's
        // and the switch-on's notes go.
        assertNull(RecorderHealth.cause(context))
        assertNull(alerts.getNotification(34))
        assertFalse(Prefs.of(context).contains("cable_stopped_adbd"))
        assertFalse(Prefs.of(context).contains("wireless_debugging_switched_on"))
    }

    /** 1.13.5's low 3: a setting the recorder missed - here the mode, its
     *  On lost - is sent again by the revive that finds it up and current,
     *  and said; the rest, in step, are not (SettingsSync). */
    @Test fun aCurrentRecorderThatMissedASettingIsSentItAgain() = runBlocking {
        val recorder = up()
        val wanted = com.jemcik.jemrec.recorder.SettingsSync.wanted(context)
        recorder.replies["W"] = "WATCH 1 since=1 watching=1 looper=ok mode=0 call=0 events=0 lastevent=0 " +
            "offhooks=0 lastoffhook=0 recording=0 voip=0 voiparmed=0 tracking=${if (wanted.tracking) 1 else 0} " +
            "answer=0 greeting=0 voipapps=${wanted.messengers} quality=${wanted.quality} form=${wanted.form} " +
            "answering=${wanted.answering} greetingbytes=${wanted.greeting.bytes} greetingsum=${wanted.greeting.sum.orEmpty()}"
        assertTrue("the switch on: a mode other than Off is wanted", wanted.mode != 0)

        assertTrue(CaptureDaemon.revive(context))

        assertEquals(listOf("P", "W", "E"), heard())
        assertEquals(wanted.mode, recorder.heard.last().payload.single().toInt())
        assertTrue(TestPhone.reviveLog(context).toString(), "revive: settings sent again: mode" in TestPhone.reviveLog(context))
    }

    @Test fun anOutOfDateRecorderOffWifiIsStillARecorderUp() = runBlocking {
        up(build = "00000000")

        assertTrue(CaptureDaemon.revive(context))

        // Down the path a dead recorder takes, as far as Wi-Fi allows: no
        // session to replace it over, and up is up.
        assertEquals(
            listOf(
                "revive: start", "revive: recorder answers, build 00000000", "revive: not on Wi-Fi",
                "revive: recorder up (connect NONE)",
            ),
            TestPhone.reviveLog(context),
        )
        assertEquals(listOf("P"), heard())
    }

    @Test fun aRecorderThatSaysNoBuildIsTakenForCurrent() = runBlocking {
        up(build = null)
        assertTrue(CaptureDaemon.revive(context))
        assertEquals(
            listOf("revive: start", "revive: recorder answers, build null", "revive: recorder up (connect NONE)"),
            TestPhone.reviveLog(context),
        )
        assertTrue(CaptureDaemon.isCurrent(context, CaptureDaemon.Answer(2, null)))
        assertTrue(CaptureDaemon.isCurrent(context, CaptureDaemon.Answer(2, FakeRecorder.bundledBuild(context))))
        assertFalse(CaptureDaemon.isCurrent(context, CaptureDaemon.Answer(2, "00000000")))
    }

    @Test fun aRecorderThatCannotReadItsJarIsTakenForCurrent() = runBlocking {
        // The recorder answers "unknown" when it cannot hash its own jar
        // (Main.jarBuild), and says the app takes that for current: left
        // alone, as one that says no build is.
        up(build = "unknown")
        assertTrue(CaptureDaemon.revive(context))
        assertEquals(
            listOf("revive: start", "revive: recorder answers, build unknown", "revive: recorder up (connect NONE)"),
            TestPhone.reviveLog(context),
        )
        assertTrue(CaptureDaemon.isCurrent(context, CaptureDaemon.Answer(2, "unknown")))
    }

    @Test fun aStartWithACurrentRecorderNeedsNoSession() = runBlocking {
        up()
        assertTrue(CaptureDaemon.ensureRunning(context).isSuccess)
        assertEquals(listOf("start: old recorder answers"), TestPhone.reviveLog(context))
        assertEquals(listOf("P"), heard())
    }

    @Test fun aStartWithAnOutOfDateRecorderAndNoSessionLeavesItForLater() = runBlocking {
        up(build = "00000000")
        // Not asked to quit: there is no session to start the next one over.
        assertTrue(CaptureDaemon.ensureRunning(context).isSuccess)
        assertEquals(listOf("start: old recorder answers"), TestPhone.reviveLog(context))
        assertEquals(listOf("P"), heard())
        assertTrue(recorder!!.isOpen)
    }

    @Test fun allowThisWifiWithoutThePermissionAsksNothing() = runBlocking {
        up()
        assertFalse(CaptureDaemon.askToAllowNetwork(context))
        assertEquals(emptyList<String>(), TestPhone.reviveLog(context))
        assertEquals(emptyList<String>(), heard())
    }

    @Test fun allowThisWifiWithThePermissionRevivesAndSaysYesWhateverItFound() = runBlocking {
        // Down and off Wi-Fi: the revive cannot bring it back, and the answer
        // is still yes - it was asked.
        shadowOf(context).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        assertTrue(CaptureDaemon.askToAllowNetwork(context))
        val log = TestPhone.reviveLog(context)
        assertEquals("revive: start", log.first())
        assertEquals("revive: recorder down (connect NONE)", log.last())
    }

    @Test fun aModeSendWaitsForOneUnderWayAndSendsTheSwitchAsItIsThen() = runBlocking {
        up()
        val sends = { recorder!!.heard.filter { it.key == "E" } }
        // The first send - a screen's check, say - is slow to be answered...
        val first = CountDownLatch(1)
        recorder!!.stall = { key ->
            if (key == "E" && sends().size == 1) {
                first.countDown()
                Thread.sleep(800)
            }
        }
        val check = async(Dispatchers.IO) { CaptureDaemon.sendMode(context) }
        assertTrue(first.await(5, TimeUnit.SECONDS))
        // ...when JemRec goes off, and its Off sends the mode too.
        RecorderSwitch.set(context, false)
        val off = async(Dispatchers.IO) { CaptureDaemon.sendMode(context) }
        delay(400)
        // It waits its turn, and the recorder hears the Off's last.
        assertEquals(1, sends().size)
        assertTrue(check.await())
        assertTrue(off.await())
        assertEquals(
            listOf(CaptureDaemon.MODE_AUTOMATIC, CaptureDaemon.MODE_OFF),
            sends().map { it.payload.single().toInt() },
        )
    }

    /** Every mode the settings make, as the recorder numbers them, and taken
     *  as sent only when it answers with it: one from before 1.24 keeps the
     *  mode it had, and goes on recording phone calls. */
    @Test fun theModeSentIsTheSettingsAndTheRecordersAnswerIsRead() = runBlocking {
        up()
        fun mode(automatic: Boolean, phoneCalls: Boolean): Int {
            RecordingMode.set(context, if (automatic) RecordingMode.AUTOMATIC else RecordingMode.ON_DEMAND)
            PhoneCallsSetting.set(context, phoneCalls)
            return CaptureDaemon.currentMode(context)
        }
        assertEquals(CaptureDaemon.MODE_AUTOMATIC, mode(automatic = true, phoneCalls = true))
        assertEquals(CaptureDaemon.MODE_ON_DEMAND, mode(automatic = false, phoneCalls = true))
        assertEquals(CaptureDaemon.MODE_ON_DEMAND_APPS, mode(automatic = false, phoneCalls = false))
        assertEquals(CaptureDaemon.MODE_AUTOMATIC_APPS, mode(automatic = true, phoneCalls = false))
        recorder!!.replies["E"] = "1"
        assertFalse("still in mode 1", CaptureDaemon.sendMode(context))
        recorder!!.replies["E"] = "3"
        assertTrue(CaptureDaemon.sendMode(context))
        assertEquals(3, recorder!!.heard.last { it.key == "E" }.payload.single().toInt())
        RecorderSwitch.set(context, false)
        assertEquals("off is off", CaptureDaemon.MODE_OFF, CaptureDaemon.currentMode(context))
    }

    @Test fun anOffWhoseSwitchIsOnAgainAfterItsModeSendStopsNoService() = runBlocking {
        up()
        shadowOf(context).clearStartedServices()
        // The Off's mode send is slow to be answered...
        val sent = CountDownLatch(1)
        recorder!!.stall = { key ->
            if (key == "E") {
                sent.countDown()
                Thread.sleep(800)
            }
        }
        RecorderSwitch.set(context, false)
        val off = async(Dispatchers.IO) { RecorderSwitch.turn(context, false) }
        assertTrue(sent.await(5, TimeUnit.SECONDS))
        // ...and JemRec is on again before it is.
        RecorderSwitch.set(context, true)
        off.await()

        // The call service is left as it is, under a JemRec that is on.
        assertEquals(
            emptyList<android.content.Intent>(),
            shadowOf(context).allStartedServices.filter { it.component?.className == CallMonitorService::class.java.name },
        )
    }

    private fun keepAlive(): Result = runBlocking {
        TestListenableWorkerBuilder<RecorderKeepAlive>(context)
            .setInputData(workDataOf("for_wifi" to false))
            .setRunAttemptCount(0)
            .build()
            .doWork()
    }

    /** Phone calls switched off: one with no recording is no missed one, by
     *  the check itself - CallVault warns that a check not told of the switch
     *  reports every call left alone. Switched on again, neither is one made
     *  while it was off; one after it is. */
    @Test fun withPhoneCallsOffTheMissedCallCheckReportsNone() = runBlocking {
        up()
        shadowOf(context).grantPermissions(Manifest.permission.READ_CALL_LOG)
        val log = FakeCallLog.install()
        val now = System.currentTimeMillis()
        fun covered(sinceMs: Long) = Prefs.of(context).edit().putLong("calls_covered_since", sinceMs).commit()
        fun reported() = org.robolectric.shadows.ShadowLog.getLogs().count { it.msg.orEmpty().startsWith("missed: ") && "with no recording" in it.msg }
        log.add(at = now - 20 * 60_000, type = android.provider.CallLog.Calls.INCOMING_TYPE, seconds = 60)
        PhoneCallsSetting.set(context, false)
        covered(now - 60 * 60_000)
        com.jemcik.jemrec.calls.MissedCalls.check(context)
        assertEquals("reported with phone calls off", 0, reported())
        PhoneCallsSetting.set(context, true)
        com.jemcik.jemrec.calls.MissedCalls.check(context)
        assertEquals("one made while it was off, reported", 0, reported())
        // The same call, were it made with the switch on: the check does look.
        covered(now - 60 * 60_000)
        com.jemcik.jemrec.calls.MissedCalls.check(context)
        assertEquals(1, reported())
    }

    @Test fun aKeepAliveRunWithTheRecorderUpCollectsThenLooksForMissedCalls() {
        up()
        // The missed-call check reads the call log, and asks nothing without it.
        shadowOf(context).grantPermissions(Manifest.permission.READ_CALL_LOG)
        assertEquals(Result.success(), keepAlive())
        // The revive's ping and its look at the recorder's settings
        // (SettingsSync), the Default USB configuration asked of the
        // recorder up (UsbDefault.check), then the reconcile's list, then the
        // missed-call check's (MissedCalls.check asks what the recorder
        // still holds).
        assertEquals(listOf("P", "W", "U", "L", "L"), heard())
        val log = TestPhone.reviveLog(context)
        assertEquals(listOf("keepalive: run (attempt 1)", "revive: start"), log.take(2))
        assertEquals("revive: recorder up (connect NONE)", log.last())
        // Off Wi-Fi the Wi-Fi watch is armed all the same, and the day's
        // auto-delete runs; no other run is started.
        assertEquals(1, TestPhone.wifiWatches(context).size)
        assertTrue(Prefs.of(context).getLong("auto_delete_last_run", 0L) > 0L)
        (HeldWork.ALL - USB_WATCH).forEach { assertEquals(it, emptyList<WorkInfo>(), work.unique(it)) }
        assertEquals(1, work.unique(USB_WATCH).size)
    }

    @Test fun aUsbWatchRunWithTheRecorderUpNeedsNothingMore() {
        up()
        val result = runBlocking { TestListenableWorkerBuilder<UsbDebuggingWatch>(context).build().doWork() }
        assertEquals(Result.success(), result)
        assertEquals(listOf("P", "W"), heard())
        assertEquals(
            listOf("usbwatch: USB debugging changed", "revive: start"),
            TestPhone.reviveLog(context).take(2),
        )
        // No fallback: no kick, no Wi-Fi watch.
        assertEquals(emptyList<WorkInfo>(), work.unique(NOW))
        assertTrue(TestPhone.wifiWatches(context).isEmpty())
    }
}
