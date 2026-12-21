package com.jemcik.jemrec.capture

import android.telecom.Call
import com.jemcik.jemrec.calls.CallTracking
import com.jemcik.jemrec.contract.Repo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Apps' own calls as the tracker tells them to the recorder (AppCalls,
 * 1.13.5): the same reading as the recorder's of Telecom's list, which it
 * replaces, and told each second only while tracking is on.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class AppCallsTest {

    private val context = RuntimeEnvironment.getApplication()
    private val sent = CopyOnWriteArrayList<AppCalls.Picture>()
    private val stamps = CopyOnWriteArrayList<Long>()
    private val made = mutableListOf<Call>()
    private val realSend = AppCalls.send
    private val realTakes = AppCalls.takes
    private var taking = true

    @Before fun setUp() {
        AppCalls.tickMs = 50L
        AppCalls.send = { _, p, at -> sent += p; stamps += at; true }
        AppCalls.takes = { taking }
    }

    @After fun tearDown() {
        AppCalls.stop(context)
        AppCalls.tickMs = 1_000L
        AppCalls.send = realSend
        AppCalls.takes = realTakes
        CallTracking.setEnabled(context, true)
    }

    @Test fun inFrontAsTelecomsListReadsIt() {
        // Every state an in-call service can be shown, against the
        // recorder's reading of its name in the list.
        val inFront = listOf(
            Call.STATE_NEW, Call.STATE_DIALING, Call.STATE_CONNECTING, Call.STATE_ACTIVE,
            Call.STATE_SELECT_PHONE_ACCOUNT, Call.STATE_PULLING_CALL, Call.STATE_AUDIO_PROCESSING,
        )
        inFront.forEach { assertEquals("state $it", AppCalls.Picture(1, 0, 1), AppCalls.picture(listOf(it))) }
        listOf(Call.STATE_SIMULATED_RINGING, Call.STATE_HOLDING, Call.STATE_DISCONNECTING).forEach {
            assertEquals("state $it", AppCalls.Picture(0, 0, 1), AppCalls.picture(listOf(it)))
        }
        // RINGING may be ANSWERED in the list: counted apart, for the
        // recorder to read the list.
        assertEquals(AppCalls.Picture(0, 1, 1), AppCalls.picture(listOf(Call.STATE_RINGING)))
        // DISCONNECTED is gone, whether or not its removal comes.
        assertEquals(AppCalls.Picture(0, 0, 0), AppCalls.picture(listOf(Call.STATE_DISCONNECTED)))
        assertEquals(
            AppCalls.Picture(1, 1, 3),
            AppCalls.picture(listOf(Call.STATE_ACTIVE, Call.STATE_RINGING, Call.STATE_HOLDING, Call.STATE_DISCONNECTED)),
        )
    }

    @Test fun theRecordersListReadingIsStillTheOneMatched() {
        // The names above stand for these, Telecom's (CallState) as the
        // recorder reads its list: a name added there changes both.
        assertTrue(
            "Checks.appCallInFront's NOT_IN_FRONT changed: match AppCalls to it",
            Repo.recorder.contains(
                "\"RINGING\", \"SIMULATED_RINGING\", \"ON_HOLD\", \"DISCONNECTING\", \"DISCONNECTED\", \"ABORTED\")",
            ),
        )
    }

    private fun appCall(state: Int): Call {
        val details = org.mockito.Mockito.mock(Call.Details::class.java)
        org.mockito.Mockito.`when`(details.hasProperty(Call.Details.PROPERTY_SELF_MANAGED)).thenReturn(true)
        org.mockito.Mockito.`when`(details.state).thenReturn(state)
        return org.mockito.Mockito.mock(Call::class.java).also {
            org.mockito.Mockito.`when`(it.details).thenReturn(details)
            made += it
        }
    }

    /** Waited for with the main looper run: each picture is made there. */
    private fun waitFor(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 3_000L
        while (!check()) {
            check(System.currentTimeMillis() < end) { "never: $what (sent $sent)" }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private fun idleFor(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    @Test fun toldEachTickWhileBoundAndTrackingIsOn() {
        CallTracking.setEnabled(context, true)
        AppCalls.start(context)
        waitFor("the empty picture told") { sent.isNotEmpty() }
        AppCalls.added(appCall(Call.STATE_ACTIVE))
        waitFor("the call told") { sent.lastOrNull() == AppCalls.Picture(1, 0, 1) }
        val count = sent.size
        waitFor("told again with nothing changed") { sent.size >= count + 2 }
        // Each stamped when it was made, on the recorder's clock.
        assertTrue("stamps out of order: $stamps", stamps.zipWithNext().all { (a, b) -> a <= b })
        AppCalls.stop(context)
        val stopped = sent.size
        idleFor(200)
        assertTrue("told after the stop", sent.size <= stopped + 1)
        assertEquals("the stop forgets the calls", AppCalls.Picture(0, 0, 0), AppCalls.current())
    }

    @Test fun nothingToldToARecorderThatTakesNone() {
        // An older recorder: its pong has no app-calls, and each picture
        // would be closed with a warning in its log.
        taking = false
        CallTracking.setEnabled(context, true)
        AppCalls.start(context)
        AppCalls.added(appCall(Call.STATE_ACTIVE))
        idleFor(300)
        assertEquals("told a recorder that takes none", emptyList<AppCalls.Picture>(), sent.toList())
    }

    @Test fun aRecorderThatStopsTakingIsNotToldEachTick() {
        // Taken once, then refused: asked again only half a minute on.
        CallTracking.setEnabled(context, true)
        var tries = 0
        AppCalls.send = { _, p, _ -> tries++; sent += p; false }
        AppCalls.start(context)
        waitFor("the first try") { tries >= 1 }
        idleFor(300)
        assertEquals("tried again each tick", 1, tries)
    }

    @Test fun aRecorderNotAnsweringIsAskedAgainAtTheNextTick() {
        // Started again mid-call: no answer to the ping, then to a picture,
        // and told as soon as it is back - not half a minute on, and no
        // warning that it refused (the 1.13.5 run, 2026-12-02).
        CallTracking.setEnabled(context, true)
        var pings = 0
        AppCalls.takes = { if (++pings < 3) null else true }
        var tries = 0
        AppCalls.send = { _, p, at -> if (++tries == 1) null else { sent += p; stamps += at; true } }
        org.robolectric.shadows.ShadowLog.clear()
        AppCalls.start(context)
        waitFor("told once it answered again") { sent.isNotEmpty() }
        assertTrue("pinged $pings times", pings >= 4)
        // JemRec's own only: Android warns of a database an earlier test left
        // open whenever it is collected, in this test on CI once (2026-12-21).
        val warned = org.robolectric.shadows.ShadowLog.getLogsForTag("JemRec").filter { it.type == android.util.Log.WARN }
        assertEquals("warned: ${warned.map { it.msg }}", emptyList<String>(), warned.map { it.msg })
    }

    @Test fun nothingToldWithTrackingOff() {
        CallTracking.setEnabled(context, false)
        AppCalls.start(context)
        AppCalls.added(appCall(Call.STATE_ACTIVE))
        idleFor(300)
        assertEquals("told with tracking off", emptyList<AppCalls.Picture>(), sent.toList())
    }
}
