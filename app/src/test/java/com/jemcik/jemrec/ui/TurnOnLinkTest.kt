package com.jemcik.jemrec.ui

import android.content.Intent
import android.os.Looper
import androidx.lifecycle.viewModelScope
import com.google.common.util.concurrent.SettableFuture
import com.jemcik.jemrec.DeepLink
import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.calls.CoverageHistory
import com.jemcik.jemrec.capture.HeldWork
import com.jemcik.jemrec.capture.TestPhone
import com.jemcik.jemrec.recorder.DebugSwitchesOff
import com.jemcik.jemrec.recorder.OffMode
import com.jemcik.jemrec.recorder.RecorderSwitch
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/** "JemRec is still off"'s Turn on (OffReminder), as the view model acts on
 *  it: home, and the record control's own On - once, only where there is
 *  something to turn on, and only with the link's secret. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class TurnOnLinkTest {

    private val context = RuntimeEnvironment.getApplication()
    private lateinit var work: HeldWork
    private lateinit var vm: MainViewModel

    @Before fun aPhoneSetUpOffWifiWithJemRecOff() {
        work = HeldWork(context)
        TestPhone.switchesOn(context)
        TestPhone.offWifi(context)
        DebugSwitchesOff.forget(context)
        TestPhone.setUp(context)
        RecorderSwitch.set(context, false)
        TestPhone.clearReviveLog(context)
        vm = MainViewModel(context, connectSession = { SettableFuture.create() })
    }

    @After fun closeAll() {
        DeepLink.consumed()
        vm.viewModelScope.cancel()
        until("the view model's work to stop") { vm.viewModelScope.coroutineContext.job.isCompleted }
        runBlocking { RecorderSwitch.turnsDone() }
        work.close()
    }

    private fun until(what: String, seconds: Long = 15, done: () -> Boolean) {
        val main = shadowOf(Looper.getMainLooper())
        val deadline = System.nanoTime() + seconds * 1_000_000_000L
        while (true) {
            main.idle()
            if (done()) return
            if (System.nanoTime() > deadline) fail("never happened: $what")
            Thread.sleep(10)
        }
    }

    private fun tapped() {
        DeepLink.offer(context, DeepLink.intent(context, DeepLink.Kind.TURN_ON))
        vm.open(DeepLink.pending.value!!)
    }

    @Test fun itGoesHomeAndTurnsJemRecOn() {
        vm.showScreen(Screen.SETTINGS)
        tapped()
        assertNull("spent", DeepLink.pending.value)
        until("JemRec on") { RecorderSwitch.isOn(context) }
        assertEquals(Screen.HOME, vm.state.value.screen)
        assertTrue(vm.state.value.enabled)
        // The turn that follows the switch, as the record control's.
        until("the revive") { "revive: start" in TestPhone.reviveLog(context) }
    }

    /** After Turn all debugging off: what went off is put back, as by the
     *  record control's On. */
    @Test fun itPutsDebuggingBack() {
        DebugSwitchesOff.setMode(context, OffMode.ALL_DEBUGGING_OFF)
        runBlocking { DebugSwitchesOff.switchOff(context) }
        assertTrue(DebugSwitchesOff.recorderGone(context))
        tapped()
        until("debugging back") { DebugSwitchesOff.switchedOff(context).isEmpty() }
        assertTrue(RecorderSwitch.isOn(context))
        assertEquals(1, TestPhone.get(context, TestPhone.USB))
    }

    /** JemRec opened from Recents after its window ended - Back, from Android
     *  14 - is started with the task's first intent, the link again: no tap,
     *  so no link. Any of them. */
    @Test fun recentsDoesNotTapItAgain() {
        for (kind in DeepLink.Kind.entries) {
            val again = DeepLink.intent(context, kind, "a.ogg").addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
            DeepLink.offer(context, again)
            assertNull("$kind", DeepLink.pending.value)
        }
        assertFalse(RecorderSwitch.isOn(context))
    }

    /** On by then, from the tile: home, and no second start. */
    @Test fun withJemRecOnAlreadyItOnlyOpens() {
        RecorderSwitch.set(context, true)
        val saves = CoverageHistory.read(context).size
        vm.showScreen(Screen.SETTINGS)
        tapped()
        until("home") { vm.state.value.screen == Screen.HOME }
        assertEquals("not saved again", saves, CoverageHistory.read(context).size)
    }

    @Test fun withSetupToDoAgainThereIsNothingToTurnOn() {
        Prefs.of(context).edit().putBoolean("setup_complete", false).commit()
        vm.showScreen(Screen.SETTINGS)
        tapped()
        until("home") { vm.state.value.screen == Screen.HOME }
        assertFalse(RecorderSwitch.isOn(context))
    }

    /** Another app's: no secret, or a wrong one. */
    @Test fun withoutTheSecretItIsNoLink() {
        DeepLink.offer(context, DeepLink.intent(context, DeepLink.Kind.TURN_ON).apply { removeExtra("link_token") })
        assertNull(DeepLink.pending.value)
        DeepLink.offer(context, DeepLink.intent(context, DeepLink.Kind.TURN_ON).putExtra("link_token", "guess"))
        assertNull(DeepLink.pending.value)
        assertFalse(RecorderSwitch.isOn(context))
    }
}
