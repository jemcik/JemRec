package com.jemcik.jemrec.recorder

import com.jemcik.jemrec.capture.FakeRecorder
import com.jemcik.jemrec.recorder.SettingsSync.Setting
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * The self-test's settings line (SelfTest.keepSettings, notTaken): a recorder
 * before 1.14 is not compared, and a greeting not taken fails the test only
 * with the answering machine on (1.14's review round 1).
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class SelfTestSettingsTest {

    private val context = RuntimeEnvironment.getApplication()

    /** A recorder before 1.14 says none of the settings: nothing is sent, and
     *  the line says why. */
    @Test fun anOlderRecorderIsNotCompared() {
        val old = DaemonClient.parseWatch(
            "WATCH 1 since=1 watching=1 looper=ok mode=0 call=0 events=0 lastevent=0 offhooks=0 lastoffhook=0 " +
                "recording=0 voip=2 voiparmed=1 tracking=1 answer=1 greeting=1",
        )!!
        FakeRecorder(context).use { recorder ->
            val lines = mutableListOf<String>()
            assertNull(runBlocking { SelfTest.keepSettings(context, old, lines) })
            assertEquals(listOf("settings:  not compared - the recorder is older than this app"), lines)
            assertEquals(emptyList<String>(), recorder.heard.map { it.key })
        }
    }

    /** A pass says what it is a pass for: never "a call would be recorded"
     *  where phone calls are off, nor a messenger's with none switched on. */
    @Test fun withPhoneCallsOffAPassSaysWhatWouldBeRecorded() {
        fun said(mode: Int, messengers: Boolean = true) = SelfTest.verdict(mode, messengers)
        assertEquals("a call would be recorded", said(DaemonClient.MODE_AUTOMATIC, messengers = false))
        assertEquals("a messenger call would be recorded; phone calls are off", said(DaemonClient.MODE_AUTOMATIC_APPS))
        assertEquals("you would be asked to record a messenger call; phone calls are off", said(DaemonClient.MODE_ON_DEMAND_APPS))
        for (mode in listOf(DaemonClient.MODE_AUTOMATIC_APPS, DaemonClient.MODE_ON_DEMAND_APPS)) {
            assertEquals("the recorder works; phone calls are off, and no messenger is switched on", said(mode, messengers = false))
        }
        assertEquals("the recorder works; recording is off", said(DaemonClient.MODE_OFF))
    }

    @Test fun aGreetingNotTakenFailsOnlyWithTheMachineOn() {
        val greeting = SettingsSync.Outcome(listOf(Setting.GREETING, Setting.QUALITY), listOf(Setting.GREETING))
        assertEquals(emptyList<Setting>(), SelfTest.notTaken(greeting, answeringOn = false))
        assertEquals(listOf(Setting.GREETING), SelfTest.notTaken(greeting, answeringOn = true))
        val both = SettingsSync.Outcome(listOf(Setting.GREETING, Setting.QUALITY), listOf(Setting.GREETING, Setting.QUALITY))
        assertEquals(listOf(Setting.QUALITY), SelfTest.notTaken(both, answeringOn = false))
        assertEquals(emptyList<Setting>(), SelfTest.notTaken(null, answeringOn = true))
    }
}
