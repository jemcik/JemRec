package com.jemcik.jemrec.capture

import android.Manifest
import android.telecom.Call
import android.telecom.TelecomManager
import com.jemcik.jemrec.answering.AnsweringMachine
import com.jemcik.jemrec.calls.CallTracking
import com.jemcik.jemrec.recordings.FakeContacts
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.shadows.ShadowLog

/**
 * Telecom's list as CallTracker keeps it: its last call removed ends the call
 * up for the next start's rule (CallMonitorService.telecomOutAtMs; review
 * round 29) - and only its last. Set at every removal, a held call's other
 * call hanging up "ended" the held one: the recorder lost and revived in
 * it, its joined start was taken for a new call, the call split in two and
 * its Record answer dropped (review round 30).
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class CallTrackerTest {

    private val context = RuntimeEnvironment.getApplication()
    private lateinit var service: org.robolectric.android.controller.ServiceController<CallTracker>
    private lateinit var tracker: CallTracker
    private val made = mutableListOf<Call>()

    @Before fun setUp() {
        // Off: the rest of a call's add and removal - the rules, the answer -
        // is not this test's; the list and its end come before that check.
        CallTracking.setEnabled(context, false)
        CallMonitorService.telecomOutAtMs = 0L
        service = Robolectric.buildService(CallTracker::class.java).create()
        tracker = service.get()
    }

    @After fun tearDown() {
        // Unbound: AppCalls stops telling, as Telecom's unbinding stops it.
        service.destroy()
        made.forEach { LiveCalls.removed(it) }
        CallMonitorService.telecomOutAtMs = 0L
        CallTracking.setEnabled(context, true)
        ShadowLog.reset()
    }

    /** android.telecom.Call has no public constructor: Mockito's inline
     *  mock maker stands in, as for Uri. */
    private fun call(id: Long): Call {
        val details = mock(Call.Details::class.java)
        `when`(details.creationTimeMillis).thenReturn(id)
        `when`(details.callDirection).thenReturn(Call.Details.DIRECTION_INCOMING)
        return mock(Call::class.java).also {
            `when`(it.details).thenReturn(details)
            made += it
        }
    }

    /** An app's own call (self-managed: WhatsApp, Meet), [state] as Telecom
     *  shows it. */
    private fun appCall(id: Long, state: Int): Call = call(id).also {
        `when`(it.details.hasProperty(Call.Details.PROPERTY_SELF_MANAGED)).thenReturn(true)
        `when`(it.details.state).thenReturn(state)
    }

    @Test fun anAppsCallIsAppCallsAlone() {
        // Tracking on: everything a phone call's add sets off would run.
        CallTracking.setEnabled(context, true)
        val app = appCall(1_000L, Call.STATE_ACTIVE)
        tracker.onCallAdded(app)
        assertEquals(AppCalls.Picture(1, 0, 1), AppCalls.current())
        assertTrue("taken for a phone call: in the list of calls a message ends", LiveCalls.none())
        assertTrue("tracked as a phone call", CallTracking.calls(context).isEmpty())
        tracker.onCallRemoved(app)
        assertEquals(AppCalls.Picture(0, 0, 0), AppCalls.current())
        assertEquals("its end taken for a phone call's", 0L, CallMonitorService.telecomOutAtMs)
        assertTrue("tracked as a phone call", CallTracking.calls(context).isEmpty())
    }

    /** A phone call rings in with no number to show, the answering machine on
     *  and tracking too, and what the tracker says of it, [said]. */
    private fun ringsWithNoNumber(presentation: Int, said: String): List<String> {
        CallTracking.setEnabled(context, true)
        AnsweringMachine.setEnabled(context, true)
        shadowOf(context).grantPermissions(Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS)
        FakeCallLog.install()
        FakeContacts.install()
        val ringing = call(1_000L)
        `when`(ringing.details.state).thenReturn(Call.STATE_RINGING)
        `when`(ringing.details.handlePresentation).thenReturn(presentation)
        tracker.onCallAdded(ringing)
        // Decided off the main thread.
        fun lines() = ShadowLog.getLogs().mapNotNull { it.msg }.filter { "calltrack: " in it }
        val until = System.nanoTime() + 20_000_000_000L
        while (lines().none { said in it } && System.nanoTime() < until) Thread.sleep(10)
        tracker.onCallRemoved(ringing)
        return lines().also { found -> assertTrue("$said: $found", found.any { said in it }) }
    }

    /** The answering machine's At once: a number the caller hid is a
     *  stranger's, and one lost on the way may be a contact's. */
    @Test fun aNumberHiddenIsNotANumberLost() {
        AnsweringMachine.setStrangersAtOnce(context, true)
        ringsWithNoNumber(TelecomManager.PRESENTATION_RESTRICTED, "the caller is a stranger")
        ShadowLog.reset()
        ringsWithNoNumber(TelecomManager.PRESENTATION_UNKNOWN, "the caller is not to be told from a stranger")
    }

    @Test fun withTheSameDelayNobodyIsLookedUp() {
        val said = ringsWithNoNumber(TelecomManager.PRESENTATION_RESTRICTED, "answering machine - ")
        assertTrue(said.toString(), said.none { "the caller is" in it })
    }

    @Test fun anAppsCallsStatesAreFollowed() {
        val app = appCall(1_000L, Call.STATE_RINGING)
        tracker.onCallAdded(app)
        assertEquals(AppCalls.Picture(0, 1, 1), AppCalls.current())
        val callback = org.mockito.ArgumentCaptor.forClass(Call.Callback::class.java)
        org.mockito.Mockito.verify(app).registerCallback(callback.capture())
        callback.value.onStateChanged(app, Call.STATE_ACTIVE)
        assertEquals(AppCalls.Picture(1, 0, 1), AppCalls.current())
        callback.value.onStateChanged(app, Call.STATE_HOLDING)
        assertEquals(AppCalls.Picture(0, 0, 1), AppCalls.current())
        tracker.onCallRemoved(app)
        org.mockito.Mockito.verify(app).unregisterCallback(callback.value)
    }

    @Test fun anAppsCallLeavesThePhoneCallsEndAlone() {
        // A phone call's end with an app's call still up is the last phone
        // call's: Telecom's list without the app's call.
        val phone = call(1_000L)
        val app = appCall(2_000L, Call.STATE_HOLDING)
        tracker.onCallAdded(phone)
        tracker.onCallAdded(app)
        tracker.onCallRemoved(phone)
        assertTrue("the phone call's end not taken", CallMonitorService.telecomOutAtMs > 0L)
        tracker.onCallRemoved(app)
    }

    @Test fun onlyTheLastCallRemovedEndsTheCallUp() {
        val held = call(1_000L)
        val other = call(2_000L)
        tracker.onCallAdded(held)
        tracker.onCallAdded(other)
        tracker.onCallRemoved(other)
        assertEquals("a call still in the list", 0L, CallMonitorService.telecomOutAtMs)
        tracker.onCallRemoved(held)
        assertTrue("the last one gone", CallMonitorService.telecomOutAtMs > 0L)
    }
}
