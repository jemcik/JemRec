package com.jemcik.jemrec.ui

import android.media.AudioManager
import android.media.AudioTrack
import com.jemcik.jemrec.answering.AnswerDiagnostics
import com.jemcik.jemrec.answering.AnsweringMachine
import com.jemcik.jemrec.answering.Greeting
import com.jemcik.jemrec.capture.CaptureDaemon
import com.jemcik.jemrec.capture.FakeRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.job
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher

/**
 * The answering machine's test call (AnswerController.startTest) against
 * each of the recorder's answers to arming it, as it is: what the user is
 * told for each refusal, and the armed state for a yes. The recorder is a
 * FakeRecorder; the replies are the protocol's (protocol.txt, XA).
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class AnswerTestCallTest {

    private val context = RuntimeEnvironment.getApplication()
    private val recorder = FakeRecorder(context).apply { replies["N"] = "ANSWER 1,60,music" }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val said = CopyOnWriteArrayList<String>()
    private val controller = AnswerController(context, scope, { said += it })

    @After fun closeAll() {
        scope.cancel()
        recorder.close()
        try {
            // The one-arming flag is the process's: an arming a failed test
            // left in flight would refuse the next test's.
            eventually("no arming in flight") { !testArming.get() }
        } finally {
            // The microphone's hold too, which a test leaves running: up to
            // 31 s, into the classes after this one, where outlivingEnds
            // finds it. Until none is left: a stop cut short as it asks
            // begins a hold of its own.
            eventually("nothing left past the screen") {
                AnswerController.outliving.coroutineContext.job.run { cancelChildren(); children.all { it.isCompleted } }
            }
            // A take's mark is the process's too.
            Greeting.letGoOfAnyTake()
        }
    }

    private fun eventually(what: String, done: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!done()) {
            if (System.nanoTime() > deadline) fail("never happened: $what")
            Thread.sleep(10)
        }
    }

    /** An outgoing test to a number that is no emergency's, answered [reply]. */
    private fun armedWith(reply: String?): String? {
        if (reply != null) recorder.replies["XA"] = reply
        controller.startTest(incoming = false, number = "+380441234567")
        eventually("the arming to be asked") { recorder.heard.any { it.key == "XA" } }
        eventually("an answer to show") { said.isNotEmpty() || controller.state.value.test == "armed" }
        return said.singleOrNull()
    }

    /** The machine's push - switched on, or a setting of it changed -
     *  brings the recorder the greeting first: with the machine off, the
     *  keep-alive does not keep it in step (SettingsSync.stale; 1.14's
     *  review round 1). The switch itself waits for the screen's checks;
     *  its push is this one. */
    @Test fun thePushSendsTheGreetingFirst() {
        Greeting.save(context, ByteArray(9_600))
        AnsweringMachine.setEnabled(context, true)
        try {
            controller.setLongest(60)
            eventually("the machine's settings to be sent") { recorder.heard.any { it.key == "N" } }
            val keys = recorder.heard.map { it.key }.filter { it.startsWith("G") || it == "N" }
            assertEquals(listOf("GQ", "GP", "N"), keys)
        } finally {
            AnsweringMachine.setEnabled(context, false)
            Greeting.delete(context)
        }
    }

    @Test fun aBadNumber() = assertEquals("that number cannot be dialled", armedWith("TEST bad-number"))

    @Test fun anEmergencyNumber() =
        assertEquals("an emergency number is never called for a test", armedWith("TEST emergency"))

    @Test fun noGreetingYet() = assertEquals(
        "the recorder does not have your greeting yet - try again in a moment",
        armedWith("TEST no-greeting"),
    )

    @Test fun aTestStillGoingOn() = assertEquals("the last test call is still going on", armedWith("TEST busy"))

    @Test fun anythingElseIsACouldNot() {
        assertEquals("the recorder could not arm a test call", armedWith("TEST none"))
    }

    /** Sent, and no word back: it may have armed all the same - an outgoing
     *  test's call going out, an incoming one's next caller answered - and
     *  the screen says so, rather than that it could not. Nothing the
     *  recorder says later tells which arming a result is, so no test is
     *  watched, rather than one read with another test's result. */
    @Test fun aRecorderThatHangsUpMayHaveArmed() {
        recorder.replies.remove("XA")
        assertEquals("the recorder did not answer, and may be placing the call all the same; how it goes is not read", armedWith(null))
        assertNull(controller.state.value.test)
        assertNull(AnswerDiagnostics.pendingTest(context))
        said.clear()
        controller.startTest(incoming = true)
        eventually("an answer") { said.isNotEmpty() }
        assertEquals(
            listOf("the recorder did not answer, and may have armed the test all the same: a call in the next three minutes may be answered with your greeting, unread"),
            said.toList(),
        )
        assertNull(AnswerDiagnostics.pendingTest(context))
    }

    /** A test from before still to be read - its watch ended unanswered - is
     *  read before another is armed: armed by the recorder and not answered,
     *  the new one would leave the old entry to be read with its result. */
    @Test fun aTestStillToBeReadIsReadBeforeTheNext() {
        val older = System.currentTimeMillis() - 10 * 60_000L
        AnswerDiagnostics.noteTestArmed(context, true, older)
        recorder.replies["XR"] = passed
        recorder.replies["XA"] = "TEST armed"
        controller.startTest(incoming = true)
        eventually("the older one read") { AnswerDiagnostics.results(context)["2G"] != null }
        assertTrue(said.toString(), said.any { "read first" in it })
        // Long enough for an arming after the read to have reached it.
        Thread.sleep(500)
        assertFalse(recorder.heard.any { it.key == "XA" })
        // Read, the next one arms: the read let the one-arming flag go.
        eventually("the read over") { controller.state.value.test == null }
        controller.startTest(incoming = true)
        eventually("armed") { recorder.heard.any { it.key == "XA" } }
    }

    /** No recorder to send it to: nothing armed, and the screen says so. */
    @Test fun withNoRecorderNothingIsArmed() {
        recorder.close()
        controller.startTest(incoming = true)
        eventually("an answer") { said.isNotEmpty() }
        assertEquals(listOf("the recorder could not arm a test call"), said.toList())
        assertNull(controller.state.value.test)
        assertNull(AnswerDiagnostics.pendingTest(context))
    }

    /** The greeting, unreadable as it is sent to the recorder - gone between
     *  the look and the read, say: not sent, and nothing thrown. Thrown, it
     *  would end the app. */
    @Test fun aGreetingThatCannotBeReadIsNotSent() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2))
        val file = Greeting.file(context)
        assertTrue(file.setReadable(false))
        try {
            runBlocking { CaptureDaemon.syncGreeting(context) }
            assertFalse(recorder.heard.any { it.key == "GP" })
        } finally {
            file.setReadable(true)
        }
    }

    @Test fun armedSaysNothingAndShowsArmed() {
        assertNull(armedWith("TEST armed"))
        assertEquals("armed", controller.state.value.test)
        // The greeting and the settings first, then the arming.
        assertEquals(listOf("GQ", "N", "XA"), recorder.heard.map { it.key }.take(3))
    }

    /** The arming carries the test's id - its window's end, which the test is
     *  kept by - for the recorder to name its results with. */
    @Test fun theArmingCarriesTheTestsId() {
        assertNull(armedWith("TEST armed"))
        val armed = AnswerDiagnostics.pendingTest(context) as AnswerDiagnostics.PendingTest.Armed
        assertEquals(armed.until, sentArming())
    }

    /** The id the recorder was sent with the arming heard last: the eight
     *  bytes before the beep's. */
    private fun sentArming(): Long {
        val payload = recorder.heard.last { it.key == "XA" }.payload
        return ByteBuffer.wrap(payload, payload.size - 9, 8).long
    }

    /** Sent, and no word back, from a recorder that names its results with
     *  the arming: the results say this arming took, and it is watched as
     *  armed - where 0.30 could only say it may have. */
    @Test fun anArmingNotAnsweredThatTookIsWatched() {
        recorder.replies.remove("XA")
        recorder.after = { key -> if (key == "XA") recorder.replies["XR"] = "RESULT 1 state=armed arming=${sentArming()}" }
        controller.startTest(incoming = true)
        eventually("armed") { controller.state.value.test == "armed" }
        assertTrue(AnswerDiagnostics.pendingTest(context) is AnswerDiagnostics.PendingTest.Armed)
        assertTrue(said.toString(), said.isEmpty())
    }

    /** ...and that did not take: the results are another arming's (or none),
     *  so nothing is armed, and the screen says it could not. */
    @Test fun anArmingNotAnsweredThatDidNotTakeCouldNot() {
        recorder.replies.remove("XA")
        recorder.replies["XR"] = "RESULT 1 state=done route=1 realms=4000 audioms=4000 tone=1 tonechunks=40 mute=1 voice=16 played=1 arming=7"
        controller.startTest(incoming = true)
        eventually("told") { said.isNotEmpty() }
        assertEquals(listOf("the recorder could not arm a test call"), said.toList())
        assertNull(controller.state.value.test)
        assertNull(AnswerDiagnostics.pendingTest(context))
        // The older test's result is not read as this one's.
        assertTrue(AnswerDiagnostics.results(context).isEmpty())
    }

    /** Results that name another arming are not this test's: the watch does
     *  not take them for its verdict, and ends saying so. */
    @Test fun anotherArmingsResultIsNotThisTests() {
        recorder.replies["XR"] = "RESULT 1 state=done route=1 realms=4000 audioms=4000 tone=1 tonechunks=40 mute=1 voice=16 played=1 arming=7"
        recorder.replies["XA"] = "TEST armed"
        controller.startTest(incoming = true)
        eventually("the watch over") { said.isNotEmpty() }
        assertEquals(listOf("the recorder no longer has this test call"), said.toList())
        assertTrue(AnswerDiagnostics.results(context).isEmpty())
        assertNull(AnswerDiagnostics.pendingTest(context))
    }

    /** Arming takes the recorder a moment: the screen shows it at once - Delete
     *  greyed, the row taking no tap - and a second start meanwhile arms
     *  nothing more. */
    @Test fun armingShowsAtOnceAndArmsOnce() {
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "XA") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["XA"] = "TEST armed"
        controller.startTest(incoming = true)
        assertEquals("arming", controller.state.value.test)
        controller.startTest(incoming = true)
        // The second start sent nothing: by the first's arming, one greeting
        // check, where a second start would have sent its own.
        eventually("the arming asked") { recorder.heard.any { it.key == "XA" } }
        Thread.sleep(300)
        assertEquals(1, recorder.heard.count { it.key == "GQ" })
        gate.countDown()
        eventually("armed") { controller.state.value.test == "armed" }
        Thread.sleep(300)
        assertEquals(1, recorder.heard.count { it.key == "XA" })
    }

    /** The screen gone - JemRec closed from Recents - while the recorder was
     *  arming the test: it is kept all the same, for the next screen to
     *  read; the recorder answers its caller either way. */
    @Test fun aTestArmedAsTheScreenClosesIsKept() {
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "XA") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["XA"] = "TEST armed"
        controller.startTest(incoming = true)
        eventually("the arming asked") { recorder.heard.any { it.key == "XA" } }
        scope.cancel()
        gate.countDown()
        eventually("the test kept") { AnswerDiagnostics.pendingTest(context) is AnswerDiagnostics.PendingTest.Armed }
        // And the arming let the one-arming flag go with the screen gone - it
        // notes the test first, then lets go: the next screen is told to read
        // the kept test, not that one is arming.
        eventually("the arming done") { !testArming.get() }
        val other = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            AnswerController(context, other, { said += it }).startTest(incoming = true)
            eventually("told") { said.any { "read first" in it } }
            assertFalse(said.toString(), said.any { "being armed" in it })
        } finally {
            other.cancel()
        }
    }

    /** An outgoing test: a recorder before 0.31 starts the call before it
     *  answers, with Android's `am`, which it runs there with no time limit
     *  (its own wakes allow `am` ten seconds a try). The answer is waited
     *  for, and the test watched, rather than left unanswered as the call
     *  goes out and run unread. */
    @Test fun aSlowArmingOfAnOutgoingTestIsWaitedFor() {
        recorder.stall = { if (it == "XA") Thread.sleep(6_000) }
        assertNull(armedWith("TEST armed"))
        assertEquals("armed", controller.state.value.test)
    }

    /**
     * Armed, then the screen gone - JemRec closed from Recents - and the call
     * taken meanwhile: the recorder answers it either way, and the next
     * screen reads how it went. Only the screen that armed it was watching,
     * and the verdict, the other route on a failure and "Did they hear it?"
     * went with it.
     */
    @Test fun aTestArmedAsTheScreenWentIsReadByTheNext() {
        recorder.replies["XR"] = "RESULT 1 state=armed"
        assertNull(armedWith("TEST armed"))
        scope.cancel()
        recorder.replies["XR"] = "RESULT 1 state=done route=1 realms=4000 audioms=4000 tone=1 tonechunks=40 mute=1 voice=16 played=1"
        val nextScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val next = AnswerController(context, nextScope, { said += it })
            next.opened()
            eventually("the result read") { AnswerDiagnostics.results(context)["2G"] != null }
            assertEquals(AnswerDiagnostics.Verdict.WORKS, AnswerDiagnostics.results(context)["2G"])
            eventually("the test over") { next.state.value.test == null }
        } finally {
            nextScope.cancel()
        }
    }

    /** A screen of the answering machine over [scope], opened. */
    private fun opened(scope: CoroutineScope): AnswerController =
        AnswerController(context, scope, { said += it }).also { it.opened() }

    private val passed = "RESULT 1 state=done route=1 realms=4000 audioms=4000 tone=0 tonechunks=0 mute=1 voice=16 played=1"

    /** Read long after its window - the screen opened again minutes after the
     *  call - the result the recorder still holds is read: it was given up
     *  unread, "no test call came". */
    @Test fun aTestReadAfterItsWindowIsStillRead() {
        AnswerDiagnostics.noteTestArmed(context, true, System.currentTimeMillis() - 10 * 60_000L)
        recorder.replies["XR"] = passed
        val screen = opened(scope)
        eventually("the result read") { AnswerDiagnostics.results(context)["2G"] != null }
        eventually("the caller asked") { screen.state.value.askHeard == "2G" }
        assertFalse(said.toString(), said.any { "no test call came" in it })
    }

    /**
     * A test whose recording stopped (1.15): filed as such for the Messages
     * row, and the caller not asked whether they heard the greeting - it was
     * not played into a dead recording, and a No would have moved the
     * greeting's route, which is not what failed. A Redmi Note 10T's test in
     * stereo said only INCONCLUSIVE (discussion #74, 2026-12-03).
     */
    @Test fun aTestWhoseRecordingStoppedIsFiledAndAsksNothing() {
        AnswerDiagnostics.noteTestArmed(context, true, System.currentTimeMillis() - 10 * 60_000L)
        recorder.replies["XR"] = "RESULT 1 state=done route=-1 realms=0 audioms=0 tone=0 tonechunks=0 mute=1" +
            " voice=13 played=-1 wifi=0 mixer=0 lost=1 aftersound=-1 form=stereo"
        val screen = opened(scope)
        eventually("the result read") { AnswerDiagnostics.results(context)["VoLTE"] != null }
        assertEquals(AnswerDiagnostics.Verdict.INCONCLUSIVE, AnswerDiagnostics.results(context)["VoLTE"])
        // Filed just after the result (AnswerController.finishTest), not with it.
        eventually("the stop filed") { AnswerDiagnostics.messagesResults(context)["VoLTE"] != null }
        assertEquals(
            AnswerDiagnostics.Messages(AnswerDiagnostics.MessageCheck.STOPPED, "stereo"),
            AnswerDiagnostics.messagesResults(context)["VoLTE"],
        )
        eventually("the test over") { screen.state.value.test == null }
        assertNull(screen.state.value.askHeard)
        assertNull(AnswerDiagnostics.pendingTest(context))
        assertEquals(AnsweringMachine.ROUTE_MUSIC, AnsweringMachine.route(context))
        assertEquals(
            AnswerDiagnostics.MessageCheck.STOPPED,
            screen.state.value.messages["VoLTE"]?.check,
        )
    }

    /** Nothing from the caller after the beep: filed, and the caller still
     *  asked about the greeting - a separate fact. A recorder before 1.15
     *  says nothing of it, and nothing is filed. */
    @Test fun aTestWithNothingAfterTheBeepIsFiled() {
        AnswerDiagnostics.noteTestArmed(context, true, System.currentTimeMillis() - 10 * 60_000L)
        recorder.replies["XR"] = "$passed lost=0 aftersound=0 form=stereo"
        val screen = opened(scope)
        eventually("the caller asked") { screen.state.value.askHeard == "2G" }
        assertEquals(
            AnswerDiagnostics.Messages(AnswerDiagnostics.MessageCheck.NONE, "stereo"),
            AnswerDiagnostics.messagesResults(context)["2G"],
        )
    }

    /** A stop filed, then a newer test of that type that ran through but
     *  heard nothing to judge (an outgoing one): the stop is not kept, so
     *  the Messages row does not go on saying it (1.15's review). */
    @Test fun aNewerTestThatRanThroughDropsTheStop() {
        AnswerDiagnostics.recordMessages(
            context, "2G", AnswerDiagnostics.Messages(AnswerDiagnostics.MessageCheck.STOPPED, "stereo"), "1",
        )
        AnswerDiagnostics.noteTestArmed(context, false, System.currentTimeMillis() - 10 * 60_000L)
        recorder.replies["XR"] = "$passed lost=0 aftersound=0 form=stereo"
        opened(scope)
        // The result is filed first and the stop dropped just after it
        // (AnswerController.finishTest): read between the two, the stop was
        // still there (CI on main, 2026-12-07).
        eventually("the result read and the stop dropped") {
            AnswerDiagnostics.results(context)["2G"] != null && AnswerDiagnostics.messagesResults(context)["2G"] == null
        }
    }

    @Test fun aRecorderBeforeTheCheckFilesNoMessages() {
        AnswerDiagnostics.noteTestArmed(context, true, System.currentTimeMillis() - 10 * 60_000L)
        recorder.replies["XR"] = passed
        val screen = opened(scope)
        // Shown once both are filed, the result and then the message check
        // (AnswerController.finishTest): nothing filed is read after both.
        eventually("the result shown") { screen.state.value.results["2G"] != null }
        assertTrue(AnswerDiagnostics.messagesResults(context).isEmpty())
    }

    /** A test call Telecom marked as on Wi-Fi is Wi-Fi Calling's result, not
     *  VoLTE's, whatever the voice network type said: a Galaxy S23's said LTE
     *  (13) for a test call on Wi-Fi from its start (that test's own result,
     *  2026-11-12, with the mark the recorder now reads). */
    @Test fun aTestOnWifiIsWifiCallingsResult() {
        AnswerDiagnostics.noteTestArmed(context, true, System.currentTimeMillis() + 60_000L)
        recorder.replies["XR"] = "RESULT 1 state=done route=-1 realms=11787 audioms=11630 tone=0 tonechunks=0" +
            " mute=1 voice=13 played=1 wifi=1"
        val screen = opened(scope)
        eventually("the result read") { AnswerDiagnostics.results(context).isNotEmpty() }
        assertEquals(mapOf("Wi-Fi Calling" to AnswerDiagnostics.Verdict.LIKELY), AnswerDiagnostics.results(context))
        eventually("the caller asked") { screen.state.value.askHeard == "Wi-Fi Calling" }
    }

    /**
     * The Galaxy S23's own sequence (2026-11-13): passed over Wi-Fi Calling,
     * through the mixer; then a VoLTE test on the call-screening route the
     * caller did not hear. The other route is tried next: the mixer's pass
     * was not the call-screening route's to keep, as a call there gets it
     * whatever the app's.
     */
    @Test fun aPassThroughTheMixerLeavesAVoiceFailureToTryTheOtherRoute() {
        // A phone on 1.0 already: the updates' one-time looks are behind it.
        AnsweringMachine.settleUpdates(context)
        AnswerDiagnostics.rememberStageOne(context, mapOf("perms" to "ok", "incallmusic" to "1", "screening" to "1"))
        AnsweringMachine.setRoute(context, AnsweringMachine.ROUTE_SCREENING)
        AnswerDiagnostics.noteTestArmed(context, true, System.currentTimeMillis() + 60_000L)
        recorder.replies["XR"] = "RESULT 1 state=done route=-1 realms=11820 audioms=11630 tone=0 tonechunks=0" +
            " mute=1 voice=13 played=1 wifi=1 mixer=1"
        val first = opened(scope)
        eventually("the caller asked") { first.state.value.askHeard == "Wi-Fi Calling" }
        assertEquals(setOf("Wi-Fi Calling"), AnswerDiagnostics.mixerTypes(context))
        first.heard("Wi-Fi Calling", true)
        // Kept through the answer: it is the same test's.
        assertEquals(setOf("Wi-Fi Calling"), AnswerDiagnostics.mixerTypes(context))
        AnswerDiagnostics.noteTestArmed(context, true, System.currentTimeMillis() + 60_000L)
        recorder.replies["XR"] = "RESULT 1 state=done route=-1 realms=13043 audioms=11630 tone=0 tonechunks=0" +
            " mute=1 voice=13 played=1 wifi=0 mixer=0"
        val second = opened(scope)
        eventually("the caller asked") { second.state.value.askHeard == "VoLTE" }
        second.heard("VoLTE", false)
        assertEquals(AnsweringMachine.ROUTE_MUSIC, AnsweringMachine.route(context))
        assertEquals(setOf("Wi-Fi Calling"), AnswerDiagnostics.mixerTypes(context))
    }

    /**
     * A Galaxy S23 updated from 0.30, as its tests left it: a test over
     * Wi-Fi Calling failed on in-call music and moved it to call-screening,
     * then passed there, filed as VoLTE. Its VoLTE callers would hear
     * nothing on 0.31 until a VoLTE test failed: put back once, its results
     * cleared - and only once.
     */
    @Test fun aPhoneMovedByATestBefore031IsPutBackOnce() {
        AnswerDiagnostics.rememberStageOne(context, mapOf("perms" to "ok", "incallmusic" to "1", "screening" to "1"))
        AnsweringMachine.setRoute(context, AnsweringMachine.ROUTE_SCREENING)
        AnswerDiagnostics.record(context, "VoLTE", AnswerDiagnostics.Verdict.WORKS)
        AnswerDiagnostics.record(context, "Wi-Fi Calling", AnswerDiagnostics.Verdict.WORKS, mixer = true)
        // Its last test's question still open, as 0.30 wrote it: gone too -
        // answered after the update, it would file the old route's test
        // under in-call music.
        com.jemcik.jemrec.Prefs.of(context).edit().putString("answer_test", "asking VoLTE").commit()
        assertTrue(AnswerDiagnostics.results(context).isEmpty())
        assertTrue(AnswerDiagnostics.mixerTypes(context).isEmpty())
        assertNull(AnswerDiagnostics.pendingTest(context))
        assertEquals(AnsweringMachine.ROUTE_MUSIC, AnsweringMachine.route(context))
        // And said: not just "not tested".
        assertEquals(AnswerDiagnostics.Cleared.ROUTES, AnswerDiagnostics.cleared(context))
        // A test's move after it stands, and the test is the news now.
        AnsweringMachine.setRoute(context, AnsweringMachine.ROUTE_SCREENING)
        AnswerDiagnostics.record(context, "VoLTE", AnswerDiagnostics.Verdict.FAILS)
        assertEquals(AnsweringMachine.ROUTE_SCREENING, AnsweringMachine.route(context))
        assertEquals(mapOf("VoLTE" to AnswerDiagnostics.Verdict.FAILS), AnswerDiagnostics.results(context))
        assertNull(AnswerDiagnostics.cleared(context))
    }

    /**
     * A phone on 0.31, its route left alone by 0.31's step: a VoLTE result
     * may still be a test over Wi-Fi Calling that 0.30 filed there, and
     * nothing says which version filed it. 1.0 clears it once, with its
     * mark and a question still to be asked about it, and says so; the rest
     * stays, and a VoLTE test after it is kept.
     */
    @Test fun aVolteResultIsClearedOnceByTheUpdateAndSaidSo() {
        // 0.31's step already behind it, its results filed since.
        AnsweringMachine.settleRoutesByPath(context)
        AnswerDiagnostics.record(context, "2G", AnswerDiagnostics.Verdict.WORKS)
        AnswerDiagnostics.record(context, "VoLTE", AnswerDiagnostics.Verdict.WORKS, mixer = true)
        com.jemcik.jemrec.Prefs.of(context).edit().putString("answer_test", "asking VoLTE").commit()

        assertEquals(mapOf("2G" to AnswerDiagnostics.Verdict.WORKS), AnswerDiagnostics.results(context))
        assertTrue(AnswerDiagnostics.mixerTypes(context).isEmpty())
        assertNull(AnswerDiagnostics.pendingTest(context))
        assertEquals(AnswerDiagnostics.Cleared.VOLTE, AnswerDiagnostics.cleared(context))

        AnswerDiagnostics.record(context, "VoLTE", AnswerDiagnostics.Verdict.FAILS)
        assertEquals(AnswerDiagnostics.Verdict.FAILS, AnswerDiagnostics.results(context)["VoLTE"])
        assertNull(AnswerDiagnostics.cleared(context))
    }

    /** The screen may read its question before the results: the step runs
     *  for that read too, so an old VoLTE question is never asked. */
    @Test fun theVolteStepRunsForTheQuestionsFirstRead() {
        AnsweringMachine.settleRoutesByPath(context)
        AnswerDiagnostics.record(context, "VoLTE", AnswerDiagnostics.Verdict.LIKELY)
        com.jemcik.jemrec.Prefs.of(context).edit().putString("answer_test", "asking VoLTE").commit()

        assertNull(AnswerDiagnostics.pendingTest(context))
    }

    /** No VoLTE result, nothing to say: a question about another type and
     *  an armed test are left as they are. */
    @Test fun aPhoneWithNoVolteResultIsToldOfNoClearing() {
        AnsweringMachine.settleRoutesByPath(context)
        AnswerDiagnostics.record(context, "2G", AnswerDiagnostics.Verdict.WORKS)
        com.jemcik.jemrec.Prefs.of(context).edit().putString("answer_test", "asking 2G").commit()

        assertEquals(mapOf("2G" to AnswerDiagnostics.Verdict.WORKS), AnswerDiagnostics.results(context))
        assertEquals(AnswerDiagnostics.PendingTest.Asking("2G"), AnswerDiagnostics.pendingTest(context))
        assertNull(AnswerDiagnostics.cleared(context))
    }

    /** The recorder's spawn reads the route first: 1.0's step runs for that
     *  read too, as 0.31's does. */
    @Test fun theVolteStepRunsForTheRoutesFirstReadToo() {
        AnsweringMachine.settleRoutesByPath(context)
        AnswerDiagnostics.record(context, "VoLTE", AnswerDiagnostics.Verdict.WORKS)
        AnsweringMachine.wire(context)
        assertEquals(null, com.jemcik.jemrec.Prefs.of(context).getString("answer_result_VoLTE", null))
        assertEquals(AnswerDiagnostics.Cleared.VOLTE, AnswerDiagnostics.cleared(context))
    }

    /** The recorder's spawn reads the route before anything reads the
     *  results: the update's step runs for that read too. */
    @Test fun theUpdatesStepRunsForTheRoutesFirstRead() {
        AnswerDiagnostics.rememberStageOne(context, mapOf("perms" to "ok", "incallmusic" to "1", "screening" to "1"))
        AnsweringMachine.setRoute(context, AnsweringMachine.ROUTE_SCREENING)
        AnswerDiagnostics.record(context, "VoLTE", AnswerDiagnostics.Verdict.WORKS)
        // What the launcher sends the recorder, read first.
        assertTrue(AnsweringMachine.wire(context).endsWith(",music"))
        assertTrue(AnswerDiagnostics.results(context).isEmpty())
    }

    /** A phone the checks put on call-screening - no in-call music - or one
     *  never moved keeps its route and results through the update. */
    @Test fun aPhoneNotMovedByATestKeepsItsRouteAndResults() {
        AnswerDiagnostics.rememberStageOne(context, mapOf("perms" to "ok", "incallmusic" to "0", "screening" to "1"))
        AnsweringMachine.setRoute(context, AnsweringMachine.ROUTE_SCREENING)
        // 2G: a VoLTE result goes in 1.0's own step (below).
        AnswerDiagnostics.record(context, "2G", AnswerDiagnostics.Verdict.WORKS)
        assertEquals(mapOf("2G" to AnswerDiagnostics.Verdict.WORKS), AnswerDiagnostics.results(context))
        assertEquals(AnsweringMachine.ROUTE_SCREENING, AnsweringMachine.route(context))
        assertNull(AnswerDiagnostics.cleared(context))
    }

    @Test fun aPhoneNeverMovedKeepsItsResults() {
        // The Honor's way: in-call music found, and on it still.
        AnswerDiagnostics.rememberStageOne(context, mapOf("perms" to "ok", "incallmusic" to "1", "screening" to "1"))
        AnswerDiagnostics.record(context, "2G", AnswerDiagnostics.Verdict.WORKS)
        AnswerDiagnostics.noteTestArmed(context, true, System.currentTimeMillis() + 60_000L)
        assertEquals(mapOf("2G" to AnswerDiagnostics.Verdict.WORKS), AnswerDiagnostics.results(context))
        assertEquals(AnsweringMachine.ROUTE_MUSIC, AnsweringMachine.route(context))
        assertTrue(AnswerDiagnostics.pendingTest(context) is AnswerDiagnostics.PendingTest.Armed)
    }

    /** A type tested again off the mixer - the same phone's Wi-Fi Calling
     *  through the modem after an update, say - is this route's again. */
    @Test fun aTypeTestedAgainOffTheMixerLosesTheMark() {
        AnswerDiagnostics.record(context, "Wi-Fi Calling", AnswerDiagnostics.Verdict.WORKS, mixer = true)
        AnswerDiagnostics.record(context, "Wi-Fi Calling", AnswerDiagnostics.Verdict.WORKS)
        assertEquals(setOf("Wi-Fi Calling"), AnswerDiagnostics.mixerTypes(context))
        AnswerDiagnostics.record(context, "Wi-Fi Calling", AnswerDiagnostics.Verdict.FAILS, mixer = false)
        assertTrue(AnswerDiagnostics.mixerTypes(context).isEmpty())
        assertEquals(AnswerDiagnostics.Verdict.FAILS, AnswerDiagnostics.results(context)["Wi-Fi Calling"])
    }

    /** Copy a report says which tests went to a call through the mixer: their
     *  route was not the one it names. */
    @Test fun theReportMarksATestThroughTheMixer() {
        AnswerDiagnostics.record(context, "Wi-Fi Calling", AnswerDiagnostics.Verdict.WORKS, mixer = true)
        opened(scope).copyReport()
        val clip = context.getSystemService(android.content.ClipboardManager::class.java).primaryClip
        val text = clip?.getItemAt(0)?.text.toString()
        assertTrue(text, text.contains("Test call on Wi-Fi Calling: WORKS (through the mixer)"))
    }

    /** Two screens open on one armed test - a second JemRec window, which one
     *  window (0.30) no longer opens; this holds for whatever else reads the
     *  entry - and one result: it is acted on once. */
    @Test fun twoScreensActOnOneResultOnce() {
        AnswerDiagnostics.noteTestArmed(context, true, System.currentTimeMillis() + 60_000L)
        recorder.replies["XR"] = "RESULT 1 state=done route=1 realms=4000 audioms=4000 tone=0 tonechunks=0 mute=0 voice=16 played=1"
        val other = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val one = opened(scope)
            val two = opened(other)
            eventually("both done") { one.state.value.test == null && two.state.value.test == null }
            Thread.sleep(500)
            assertEquals(said.toString(), 1, said.count { "did not stay muted" in it })
        } finally {
            other.cancel()
        }
    }

    /** Read in the background and the screen gone before "Did they hear
     *  it?" was answered: the next screen asks it. */
    @Test fun theQuestionWaitsForTheNextScreen() {
        AnswerDiagnostics.noteTestArmed(context, true, System.currentTimeMillis() + 60_000L)
        recorder.replies["XR"] = passed
        val first = opened(scope)
        eventually("asked") { first.state.value.askHeard == "2G" }
        scope.cancel()
        val other = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val next = opened(other)
            eventually("asked again") { next.state.value.askHeard == "2G" }
        } finally {
            other.cancel()
        }
    }

    /** A recorder that restarted forgot the armed test ("none"): the screen
     *  says so at once, rather than waiting out the window and then saying
     *  that no call came. */
    @Test fun aRecorderThatForgotTheTestEndsItAtOnce() {
        AnswerDiagnostics.noteTestArmed(context, true, System.currentTimeMillis() + 3 * 60_000L)
        recorder.replies["XR"] = "RESULT 1 state=none"
        val screen = opened(scope)
        eventually("the test called off") { said.any { "the recorder restarted" in it } && screen.state.value.test == null }
    }

    /** Read late, and the recorder not to be asked just then: the test is
     *  kept for the next opening, not called a test nobody rang. */
    @Test fun aLateReadTheRecorderDidNotAnswerKeepsTheTest() {
        AnswerDiagnostics.noteTestArmed(context, true, System.currentTimeMillis() - 10 * 60_000L)
        recorder.replies.remove("XR")
        val screen = opened(scope)
        eventually("the read given up") { said.any { "could not be asked" in it } && screen.state.value.test == null }
        assertFalse(said.toString(), said.any { "no test call came" in it })
        assertTrue(AnswerDiagnostics.pendingTest(context) is AnswerDiagnostics.PendingTest.Armed)
    }

    /** Answered once - the call under way - and the watch over before it
     *  ended: how it went is not known yet, so the test is kept for the next
     *  opening, not called a test nobody rang. */
    @Test fun aTestStillRunningAsTheWatchEndsIsKept() {
        AnswerDiagnostics.noteTestArmed(context, true, System.currentTimeMillis() - 10 * 60_000L)
        recorder.replies["XR"] = "RESULT 1 state=running"
        val screen = opened(scope)
        eventually("the watch over") { said.any { "still going on" in it } && screen.state.value.test == null }
        assertFalse(said.toString(), said.any { "no test call came" in it })
        assertTrue(AnswerDiagnostics.pendingTest(context) is AnswerDiagnostics.PendingTest.Armed)
    }

    /** Read again at the front while the recorder arms a new test - the
     *  dialer's call screen over JemRec, say - a test another screen keeps
     *  is not taken up: the arming stands, and that test is not said to have
     *  had no call. */
    @Test fun aReadWhileArmingLeavesTheArmingAlone() {
        recorder.replies["XR"] = "RESULT 1 state=armed"
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "XA") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["XA"] = "TEST armed"
        controller.startTest(incoming = true)
        eventually("the arming asked") { recorder.heard.any { it.key == "XA" } }
        AnswerDiagnostics.noteTestArmed(context, true, System.currentTimeMillis() - 10 * 60_000L)
        controller.readPendingTest()
        assertEquals("arming", controller.state.value.test)
        gate.countDown()
        eventually("armed") { controller.state.value.test == "armed" }
        Thread.sleep(500)
        assertFalse(said.toString(), said.any { "no test call came" in it })
        assertTrue(controller.state.value.testUntil > System.currentTimeMillis())
    }

    /** A screen watching a test while a newer one is armed elsewhere: its
     *  watch ends without taking the newer test, and watches that one on. */
    @Test fun aWatchWhoseTestWasReplacedWatchesTheNewOne() {
        val older = System.currentTimeMillis() - 10 * 60_000L
        AnswerDiagnostics.noteTestArmed(context, true, older)
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "XR") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["XR"] = "RESULT 1 state=armed"
        val screen = opened(scope)
        eventually("the recorder asked") { recorder.heard.any { it.key == "XR" } }
        val newer = System.currentTimeMillis() + 60_000L
        AnswerDiagnostics.noteTestArmed(context, true, newer)
        gate.countDown()
        eventually("the newer test watched") { screen.state.value.test == "armed" && screen.state.value.testUntil == newer }
        assertEquals(AnswerDiagnostics.PendingTest.Armed(true, newer), AnswerDiagnostics.pendingTest(context))
        assertFalse(said.toString(), said.any { "no test call came" in it })
    }

    /** ...and a result read as another screen had already taken it and
     *  armed a newer test: that one is watched on here too. */
    @Test fun aResultTakenElsewhereWithANewerTestArmedWatchesThatOne() {
        val older = System.currentTimeMillis() + 60_000L
        AnswerDiagnostics.noteTestArmed(context, true, older)
        val gate = CountDownLatch(1)
        recorder.replies["XR"] = passed
        // The recorder armed for the newer test after it gave the result:
        // the next reply, set once this one's line is read - set after it
        // was written, the newer test's first read could come first and get
        // the result again.
        recorder.stall = {
            if (it == "XR") {
                recorder.replies["XR"] = "RESULT 1 state=armed"
                gate.await(10, TimeUnit.SECONDS)
            }
        }
        val screen = opened(scope)
        eventually("the recorder asked") { recorder.heard.any { it.key == "XR" } }
        // The other screen: it read the result, put it down, and armed again.
        assertTrue(AnswerDiagnostics.takeArmedTest(context, older, asking = null))
        AnswerDiagnostics.record(context, "2G", AnswerDiagnostics.Verdict.FAILS)
        val newer = System.currentTimeMillis() + 3 * 60_000L
        AnswerDiagnostics.noteTestArmed(context, true, newer)
        gate.countDown()
        eventually("the newer test watched") { screen.state.value.test == "armed" && screen.state.value.testUntil == newer }
        assertEquals(AnswerDiagnostics.PendingTest.Armed(true, newer), AnswerDiagnostics.pendingTest(context))
        // Not put down again here, and shown as the other screen put it.
        assertEquals(AnswerDiagnostics.Verdict.FAILS, AnswerDiagnostics.results(context)["2G"])
        assertEquals(AnswerDiagnostics.Verdict.FAILS, screen.state.value.results["2G"])
    }

    /** A watch ending on a call still under way, its test taken meanwhile by
     *  another screen that armed a newer one: the newer one is watched on,
     *  not "still going on" said of a test no longer this screen's. */
    @Test fun aWatchEndingOnACallUnderWayFollowsANewerTest() {
        val older = System.currentTimeMillis() - 10 * 60_000L
        AnswerDiagnostics.noteTestArmed(context, true, older)
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "XR") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["XR"] = "RESULT 1 state=running"
        val screen = opened(scope)
        eventually("the recorder asked") { recorder.heard.any { it.key == "XR" } }
        val newer = System.currentTimeMillis() + 60_000L
        AnswerDiagnostics.noteTestArmed(context, true, newer)
        gate.countDown()
        eventually("the newer test watched") { screen.state.value.testUntil == newer && screen.state.value.test != null }
        assertFalse(said.toString(), said.any { "still going on" in it })
    }

    /** ...and taken there and asking its question, from a call under way here:
     *  the question is asked here too, and nothing said of this watch's
     *  test. */
    @Test fun aWatchEndingOnACallUnderWayShowsTheQuestionAskedElsewhere() {
        val older = System.currentTimeMillis() - 10 * 60_000L
        AnswerDiagnostics.noteTestArmed(context, true, older)
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "XR") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["XR"] = "RESULT 1 state=running"
        val screen = opened(scope)
        eventually("the recorder asked") { recorder.heard.any { it.key == "XR" } }
        assertTrue(AnswerDiagnostics.takeArmedTest(context, older, asking = "2G"))
        gate.countDown()
        eventually("asked here") { screen.state.value.askHeard == "2G" && screen.state.value.test == null }
        assertFalse(said.toString(), said.any { "still going on" in it })
    }

    /** A watch ending unanswered, its test taken meanwhile by another screen
     *  that armed a newer one: the newer one is watched on, not "could not
     *  be asked" said of a test no longer this screen's. */
    @Test fun aWatchEndingUnansweredFollowsANewerTest() {
        AnswerDiagnostics.noteTestArmed(context, true, System.currentTimeMillis() - 10 * 60_000L)
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "XR") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies.remove("XR")
        val screen = opened(scope)
        eventually("the recorder asked") { recorder.heard.any { it.key == "XR" } }
        val newer = System.currentTimeMillis() + 60_000L
        AnswerDiagnostics.noteTestArmed(context, true, newer)
        gate.countDown()
        eventually("the newer test watched") { screen.state.value.testUntil == newer && screen.state.value.test != null }
        assertFalse(said.toString(), said.any { "could not be asked" in it })
    }

    /** ...and taken there and done with: nothing shown, nothing said. */
    @Test fun aWatchEndingUnansweredAfterTheTestWasDoneElsewhereSaysNothing() {
        val older = System.currentTimeMillis() - 10 * 60_000L
        AnswerDiagnostics.noteTestArmed(context, true, older)
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "XR") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies.remove("XR")
        val screen = opened(scope)
        eventually("the recorder asked") { recorder.heard.any { it.key == "XR" } }
        assertTrue(AnswerDiagnostics.takeArmedTest(context, older, asking = null))
        gate.countDown()
        eventually("the watch over") { screen.state.value.test == null }
        Thread.sleep(300)
        assertFalse(said.toString(), said.any { "could not be asked" in it })
        assertNull(screen.state.value.askHeard)
    }

    /** One test armed at a time, whichever screen arms it - JemRec swiped
     *  away and opened again while the recorder was still arming, say: the
     *  entry kept is whichever answer came last, and the recorder's state
     *  whichever arming reached it last, so two at once could be filed under
     *  each other. */
    @Test fun oneArmingAtATimeAcrossScreens() {
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "XA") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["XA"] = "TEST armed"
        controller.startTest(incoming = true)
        eventually("the arming asked") { recorder.heard.any { it.key == "XA" } }
        val other = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val second = AnswerController(context, other, { said += it })
            second.startTest(incoming = true)
            assertTrue(said.toString(), said.any { "being armed" in it })
            assertNull(second.state.value.test)
            gate.countDown()
            eventually("armed") { controller.state.value.test == "armed" }
            Thread.sleep(300)
            assertEquals(1, recorder.heard.count { it.key == "XA" })
        } finally {
            other.cancel()
        }
    }

    /** Stopped, a preview can be played again at once: the stopped one held
     *  every tap off until its length was out. */
    @Test fun aStoppedPreviewPlaysAgain() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2 * 10))
        val made = java.util.concurrent.atomic.AtomicInteger()
        val screen = AnswerController(context, scope, { said += it }, previewOf = { pcm -> made.incrementAndGet(); Greeting.preview(pcm) })
        screen.togglePreview()
        eventually("playing") { screen.state.value.playing }
        screen.togglePreview()
        assertFalse(screen.state.value.playing)
        screen.togglePreview()
        eventually("playing again") { screen.state.value.playing }
        assertEquals(2, made.get())
        screen.togglePreview()
    }

    /** A preview still being started when Record is tapped - its player not
     *  yet made - is not started: it would play over the loudspeaker into the
     *  take. */
    @Test fun aPreviewBeingStartedIsNotStartedUnderATake() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2 * 3))
        val making = CountDownLatch(1)
        val made = CountDownLatch(1)
        val screen = AnswerController(context, scope, { said += it }, previewOf = { pcm ->
            making.countDown()
            made.await(10, TimeUnit.SECONDS)
            Greeting.preview(pcm)
        })
        screen.togglePreview()
        assertTrue(making.await(10, TimeUnit.SECONDS))
        screen.startTake()
        made.countDown()
        Thread.sleep(500)
        assertFalse(screen.state.value.playing)
    }

    /** A take stopped and still being processed takes a preview of the
     *  greeting there is: refused, the tap did nothing for up to half a
     *  minute, with no sign. */
    @Test fun aPreviewPlaysWhileATakeIsProcessed() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2 * 3))
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "GT") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies["GS"] = "TAKE 96000"
        val made = java.util.concurrent.atomic.AtomicInteger()
        val screen = AnswerController(context, scope, { said += it }, previewOf = { pcm -> made.incrementAndGet(); Greeting.preview(pcm) })
        screen.startTake()
        eventually("recording") { screen.state.value.recordingTake }
        screen.stopTake()
        eventually("the take being fetched") { recorder.heard.any { it.key == "GT" } }
        screen.togglePreview()
        eventually("playing") { screen.state.value.playing }
        assertEquals(1, made.get())
        gate.countDown()
    }

    /** Stop tapped and not yet answered: the microphone may still be open,
     *  and a preview over the loudspeaker would end the new take. */
    @Test fun noPreviewBeforeTheRecorderAnswersStop() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2 * 3))
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "GS") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies["GS"] = "TAKE 0"
        val made = java.util.concurrent.atomic.AtomicInteger()
        val screen = AnswerController(context, scope, { said += it }, previewOf = { pcm -> made.incrementAndGet(); Greeting.preview(pcm) })
        screen.startTake()
        eventually("recording") { screen.state.value.recordingTake }
        screen.stopTake()
        eventually("the take asked to stop") { recorder.heard.any { it.key == "GS" } }
        screen.togglePreview()
        Thread.sleep(500)
        assertEquals(0, made.get())
        gate.countDown()
        eventually("answered") { !screen.state.value.takeListening }
    }

    /** A greeting that cannot be saved - a full disk - is said on its row:
     *  thrown, it ended the app. */
    @Test fun aGreetingThatCannotBeSavedIsSaidOnItsRow() {
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies["GS"] = "TAKE 1"
        val rate = Greeting.RATE
        recorder.take = ShortArray(rate * 3) { i ->
            if (i in rate / 2 until rate * 5 / 2) (5000 * kotlin.math.sin(2 * Math.PI * 220 * i / rate)).toInt().toShort() else 0
        }.let { samples ->
            java.nio.ByteBuffer.allocate(samples.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply { samples.forEach { putShort(it) } }.array()
        }
        val thrown = CopyOnWriteArrayList<Throwable>()
        val watched = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, t -> thrown += t })
        val dir = Greeting.file(context).parentFile!!
        try {
            val screen = AnswerController(context, watched, { said += it })
            screen.startTake()
            eventually("recording") { screen.state.value.recordingTake }
            assertTrue(dir.setWritable(false))
            screen.stopTake()
            eventually("said") { screen.state.value.greetingProblem != null }
            assertEquals("The greeting could not be saved. Is the phone's storage full?", screen.state.value.greetingProblem)
            assertEquals(emptyList<Throwable>(), thrown.toList())
        } finally {
            dir.setWritable(true)
            watched.cancel()
        }
    }

    /** The verdict's own words - a microphone that would not mute - are told
     *  on the test's screen, and only logged over another. */
    @Test fun aVerdictsWordsAreToldOnlyOnItsScreen() {
        recorder.replies["XR"] = "RESULT 1 state=done route=1 realms=4000 audioms=4000 tone=0 tonechunks=0 mute=0 voice=16 played=1"
        for (onIt in listOf(false, true)) {
            said.clear()
            val told = CopyOnWriteArrayList<String>()
            AnswerDiagnostics.noteTestArmed(context, true, System.currentTimeMillis() + 60_000L)
            val screen = AnswerController(context, scope, { said += it }, tell = { told += it }, shown = { onIt })
            screen.opened()
            eventually("read") { (said + told).any { "did not stay muted" in it } }
            assertEquals(onIt, told.any { "did not stay muted" in it })
        }
    }

    /** The screen left with a take recording - Back, a link: it is stopped on
     *  the recorder and not kept. It went on unseen, and a call played over
     *  the loudspeaker meanwhile became the greeting every caller hears. */
    @Test fun leavingTheScreenStopsATakeAndKeepsTheGreeting() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2 * 3))
        val before = Greeting.file(context).readBytes()
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies["GS"] = "TAKE 0"
        val screen = AnswerController(context, scope, { said += it })
        screen.startTake()
        eventually("recording") { screen.state.value.recordingTake }
        screen.left()
        eventually("stopped") { recorder.heard.any { it.key == "GS" } }
        assertFalse(screen.state.value.recordingTake)
        Thread.sleep(500)
        assertFalse("not fetched", recorder.heard.any { it.key == "GT" })
        assertTrue(Greeting.file(context).readBytes().contentEquals(before))
    }

    /** Stop not answered: the recorder may record on to its own limit, so
     *  the microphone is held - no preview into it. */
    @Test fun anUnansweredStopHoldsTheMicrophone() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2 * 3))
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies.remove("GS")
        val made = java.util.concurrent.atomic.AtomicInteger()
        val screen = AnswerController(context, scope, { said += it }, previewOf = { pcm -> made.incrementAndGet(); Greeting.preview(pcm) })
        screen.startTake()
        eventually("recording") { screen.state.value.recordingTake }
        screen.stopTake()
        eventually("the stop asked") { recorder.heard.any { it.key == "GS" } }
        eventually("past the stop") { recorder.heard.any { it.key == "GT" } }
        assertTrue(screen.state.value.takeListening)
        screen.togglePreview()
        Thread.sleep(300)
        assertEquals(0, made.get())
    }

    /** A take the recorder did not send is not called silence: "Nothing was
     *  heard" blamed the voice for a recorder restarted, or a socket cut. */
    @Test fun aTakeNotSentIsNotCalledSilence() {
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies["GS"] = "TAKE 96000"
        val screen = AnswerController(context, scope, { said += it })
        screen.startTake()
        eventually("recording") { screen.state.value.recordingTake }
        screen.stopTake()
        eventually("said") { screen.state.value.greetingProblem != null }
        assertEquals("The recorder did not send the take. Try again.", screen.state.value.greetingProblem)
    }

    /** Stop answered with nothing - before the recorder's first read, or its
     *  microphone not opened: "Nothing was recorded", not a take unsent. */
    @Test fun anEmptyTakeIsNothingRecorded() {
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies["GS"] = "TAKE 0"
        val screen = AnswerController(context, scope, { said += it })
        screen.startTake()
        eventually("recording") { screen.state.value.recordingTake }
        screen.stopTake()
        eventually("said") { screen.state.value.greetingProblem != null }
        assertEquals("Nothing was recorded. Try again.", screen.state.value.greetingProblem)
        assertFalse("nothing fetched", recorder.heard.any { it.key == "GT" })
    }

    /** A take marks the whole process while it may have the microphone -
     *  nothing JemRec plays starts then - and the stop's answer lets go. */
    @Test fun aTakeMarksTheProcessUntilStopped() {
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies["GS"] = "TAKE 0"
        val screen = AnswerController(context, scope, { said += it })
        screen.startTake()
        assertTrue(Greeting.takeListening)
        eventually("recording") { screen.state.value.recordingTake }
        screen.stopTake()
        eventually("let go") { !Greeting.takeListening }
    }

    /** Another screen's take - a second window - holds the microphone: this
     *  one neither starts a take (the recorder would answer "busy" and the
     *  hold was let go mid-take), nor previews the greeting into it, nor
     *  deletes it. */
    @Test fun anotherScreensTakeIsLeftAlone() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2 * 3))
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies["GS"] = "TAKE 0"
        val made = java.util.concurrent.atomic.AtomicInteger()
        val one = AnswerController(context, scope, { said += it })
        val other = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val two = AnswerController(context, other, { said += it }, previewOf = { pcm -> made.incrementAndGet(); Greeting.preview(pcm) })
            one.startTake()
            eventually("recording") { one.state.value.recordingTake }
            two.togglePreview()
            two.startTake()
            two.deleteGreeting()
            Thread.sleep(500)
            assertEquals(0, made.get())
            assertEquals(1, recorder.heard.count { it.key == "GR" })
            assertTrue(Greeting.present(context))
            assertTrue(Greeting.takeListening)
        } finally {
            other.cancel()
        }
    }

    /** A hold left from a screen closed since - its stops unanswered - is
     *  not let go of a later screen's take: playing would be let into it. */
    @Test fun aClosedScreensHoldLeavesALaterScreensTake() {
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies.remove("GS")
        val one = AnswerController(context, scope, { said += it }, takeLimitMs = 1_500)
        one.startTake()
        eventually("recording") { one.state.value.recordingTake }
        one.stopTake()
        eventually("the stop asked") { recorder.heard.any { it.key == "GS" } }
        // Closed: a second stop, unanswered too, its hold timed from now.
        one.close()
        eventually("the first hold let go") { !Greeting.takeListening }
        val other = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val two = AnswerController(context, other, { said += it })
            two.startTake()
            eventually("the later take recording") { two.state.value.recordingTake }
            Thread.sleep(2_000)
            assertTrue(Greeting.takeListening)
            assertTrue(two.state.value.takeListening)
        } finally {
            other.cancel()
        }
    }

    /** Left mid-take with the stop unanswered: the hold is timed from the
     *  take's start, not from the leaving - every playing in the app was
     *  refused up to half a minute too long. */
    @Test fun aTakeLeftIsHeldFromItsStart() {
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies.remove("GS")
        val screen = AnswerController(context, scope, { said += it }, takeLimitMs = 2_000)
        screen.startTake()
        eventually("recording") { screen.state.value.recordingTake }
        Thread.sleep(1_500)
        screen.left()
        eventually("the stop asked") { recorder.heard.any { it.key == "GS" } }
        Thread.sleep(1_200)
        assertFalse("let go at the start's limit", Greeting.takeListening)
    }

    /** Stop never answered: the hold is let go at the recorder's own limit,
     *  not kept for good. */
    @Test fun anUnansweredStopIsLetGoAtTheRecordersLimit() {
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies.remove("GS")
        val screen = AnswerController(context, scope, { said += it }, takeLimitMs = 1_500)
        screen.startTake()
        eventually("recording") { screen.state.value.recordingTake }
        screen.stopTake()
        eventually("the stop asked") { recorder.heard.any { it.key == "GS" } }
        eventually("let go") { !screen.state.value.takeListening && !Greeting.takeListening }
    }

    /** Half a second of room, two of speech, half a second of room: a take
     *  that makes a greeting. */
    private fun speech(): ByteArray {
        val rate = Greeting.RATE
        val samples = ShortArray(rate * 3) { i ->
            if (i in rate / 2 until rate * 5 / 2) (5000 * kotlin.math.sin(2 * Math.PI * 220 * i / rate)).toInt().toShort() else 0
        }
        return java.nio.ByteBuffer.allocate(samples.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .apply { samples.forEach { putShort(it) } }.array()
    }

    /** Stop, then the screen closed from Recents while the take is fetched:
     *  the greeting is made and saved all the same. It went with the screen,
     *  and the take the user had stopped was never saved. */
    @Test fun aStoppedTakeIsKeptWhenItsScreenCloses() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2 * 20))
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "GT") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies["GS"] = "TAKE 1"
        recorder.take = speech()
        val screenScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val screen = AnswerController(context, screenScope, { said += it })
        screen.startTake()
        eventually("recording") { screen.state.value.recordingTake }
        screen.stopTake()
        eventually("the take being fetched") { recorder.heard.any { it.key == "GT" } }
        screenScope.cancel()
        screen.close()
        gate.countDown()
        eventually("the new greeting saved") { Greeting.file(context).length() < Greeting.RATE * 2 * 10L }
    }

    /** A take made past its screen that is no greeting - nothing heard -
     *  says so on the screen opened since, once: it showed the old greeting
     *  with no word of the take. */
    @Test fun aTakesEndingPastItsScreenShowsOnTheNext() {
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "GT") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies["GS"] = "TAKE 1"
        recorder.take = ByteArray(Greeting.RATE * 2 * 3)
        val screenScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val screen = AnswerController(context, screenScope, { said += it })
        screen.startTake()
        eventually("recording") { screen.state.value.recordingTake }
        screen.stopTake()
        eventually("the take being fetched") { recorder.heard.any { it.key == "GT" } }
        screenScope.cancel()
        gate.countDown()
        eventually("made") { Greeting.making.value == null }
        val next = AnswerController(context, scope, { said += it })
        next.readTakeEnding()
        assertEquals("Nothing was heard. Hold the phone as for a call, and speak.", next.state.value.greetingProblem)
        next.readTakeEnding()
        assertEquals("said once", Greeting.takeEnding(), null)
        // A sentence in the language JemRec had: gone with it.
        next.languageChanged()
        assertNull(next.state.value.greetingProblem)
    }

    /** A reload - one a screen closed since runs too, Delete all for good's
     *  reading outliving it - leaves a take's ending for the screen at the
     *  front, where it took it away to nowhere. */
    @Test fun aReloadLeavesATakesEndingForTheScreenInFront() {
        Greeting.ended { "Nothing was heard. Hold the phone as for a call, and speak." }
        val closed = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val gone = AnswerController(context, closed, { said += it })
        closed.cancel()
        gone.reload()
        val front = AnswerController(context, scope, { said += it })
        front.readTakeEnding()
        assertEquals("Nothing was heard. Hold the phone as for a call, and speak.", front.state.value.greetingProblem)
    }

    /** A greeting saved and not sent to the recorder, its screen closed
     *  meanwhile: the next screen shows the greeting with no fault of it -
     *  it was told in red that the recorder "will get this greeting", and
     *  went on saying so after the recorder had it. */
    @Test fun aGreetingNotSentIsNoEndingForTheNextScreen() {
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "GT") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies["GS"] = "TAKE 1"
        recorder.replies.remove("GP")
        recorder.take = speech()
        val screenScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val screen = AnswerController(context, screenScope, { said += it })
        screen.startTake()
        eventually("recording") { screen.state.value.recordingTake }
        screen.stopTake()
        eventually("the take being fetched") { recorder.heard.any { it.key == "GT" } }
        screenScope.cancel()
        gate.countDown()
        eventually("sent, or not") { recorder.heard.any { it.key == "GP" } }
        eventually("made") { Greeting.making.value == null }
        assertTrue(Greeting.present(context))
        assertNull(Greeting.takeEnding())
    }

    /** Told another screen was arming a test, and that arming armed
     *  nothing - its screen closed meanwhile: why is said here too, where
     *  its words went with the screen that armed it. */
    @Test fun aScreenThatWaitedForAnotherArmingSaysWhyItArmedNothing() {
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "XA") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["XA"] = "TEST busy"
        val closed = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val first = AnswerController(context, closed, { })
        first.startTest(incoming = true)
        eventually("the arming asked") { recorder.heard.any { it.key == "XA" } }
        controller.startTest(incoming = true)
        eventually("told") { said.isNotEmpty() }
        closed.cancel()
        gate.countDown()
        eventually("told why") { said.size == 2 }
        assertEquals(listOf("a test call is being armed already", "the last test call is still going on"), said.toList())
    }

    /** The usual way to a second screen: JemRec closed from Recents and
     *  opened again while the recorder armed. The screen opened waits for
     *  that arming from its opening, a Test tap meanwhile included, and says
     *  once why it armed nothing. */
    @Test fun aScreenOpenedDuringAnArmingThatArmedNothingSaysWhy() {
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "XA") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["XA"] = "TEST no-greeting"
        val closed = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        AnswerController(context, closed, { }).startTest(incoming = true)
        eventually("the arming asked") { recorder.heard.any { it.key == "XA" } }
        closed.cancel()
        controller.readPendingTest()
        controller.startTest(incoming = true)
        eventually("told") { said.isNotEmpty() }
        gate.countDown()
        eventually("told why") { said.size == 2 }
        Thread.sleep(600)
        assertEquals(
            listOf("a test call is being armed already", "the recorder does not have your greeting yet - try again in a moment"),
            said.toList(),
        )
    }

    /** A screen that waited for another's arming, and armed its own the
     *  moment that one was over: each arming's words said once - the
     *  awaited one's by the wait, its own by itself - where the wait ran on
     *  into the new arming and said its words a second time, and the
     *  awaited one's never. The waiting screen's looks are the test's to
     *  make (as in aWaitEndsAtTheNextArmingAndWaitsForThatOneToo): its next
     *  one comes once its own arming is over. One that comes while it is
     *  still under way is aWaitEndsAtItsOwnScreensArmingAndLeavesItsWordsToIt. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun aWaitSaysTheAwaitedArmingsWordsNotTheNextOnes() {
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "XA") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["XA"] = "TEST no-greeting"
        val closed = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        AnswerController(context, closed, { }).startTest(incoming = true)
        eventually("the arming asked") { recorder.heard.any { it.key == "XA" } }
        closed.cancel()
        val looks = TestCoroutineScheduler()
        val screenScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(looks))
        val screen = AnswerController(context, screenScope, { said += it })
        try {
            screen.readPendingTest()
            gate.countDown()
            eventually("that arming over") { !testArming.get() }
            // Its reply was read before its stall: the next arming's is this.
            recorder.replies["XA"] = "TEST busy"
            screen.startTest(incoming = true)
            eventually("its own said") { said.isNotEmpty() }
            eventually("its own over") { !testArming.get() }
            looks.advanceTimeBy(250)
            looks.runCurrent()
            assertEquals(
                listOf("the last test call is still going on", "the recorder does not have your greeting yet - try again in a moment"),
                said.toList(),
            )
        } finally {
            screenScope.cancel()
        }
    }

    /** ...and the screen's own arming still under way when the wait looks
     *  again - the user tapped Test the moment the awaited one was over: the
     *  awaited one's words are said then, and the wait does not go on to
     *  wait for the screen's own arming, whose words that arming says
     *  itself. Waited for, they were said twice. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun aWaitEndsAtItsOwnScreensArmingAndLeavesItsWordsToIt() {
        val first = CountDownLatch(1)
        val second = CountDownLatch(1)
        val armings = java.util.concurrent.atomic.AtomicInteger()
        recorder.stall = { if (it == "XA") (if (armings.incrementAndGet() == 1) first else second).await(10, TimeUnit.SECONDS) }
        recorder.replies["XA"] = "TEST no-greeting"
        val closed = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        AnswerController(context, closed, { }).startTest(incoming = true)
        eventually("the first arming asked") { armings.get() == 1 }
        closed.cancel()
        val looks = TestCoroutineScheduler()
        val screenScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(looks))
        val screen = AnswerController(context, screenScope, { said += it })
        try {
            screen.readPendingTest()
            first.countDown()
            eventually("the first over") { !testArming.get() }
            // Its reply was read before its stall: the screen's own is this.
            recorder.replies["XA"] = "TEST busy"
            screen.startTest(incoming = true)
            eventually("its own asked") { armings.get() == 2 }
            looks.advanceTimeBy(250)
            looks.runCurrent()
            assertEquals(listOf("the recorder does not have your greeting yet - try again in a moment"), said.toList())
            second.countDown()
            eventually("its own said") { said.size == 2 }
            repeat(4) {
                looks.advanceTimeBy(250)
                looks.runCurrent()
            }
            assertEquals(
                listOf("the recorder does not have your greeting yet - try again in a moment", "the last test call is still going on"),
                said.toList(),
            )
        } finally {
            second.countDown()
            screenScope.cancel()
        }
    }

    /** Why another screen's arming armed nothing is a snackbar only while
     *  the waiting screen is shown, as a test's ending is; over the list or
     *  Settings it is Diagnostics' log's alone. It came up over whatever was
     *  shown. */
    @Test fun anotherArmingsWordsAreToldOnlyOnTheWaitingScreen() {
        for (onIt in listOf(false, true)) {
            said.clear()
            recorder.heard.clear()
            val told = CopyOnWriteArrayList<String>()
            val gate = CountDownLatch(1)
            recorder.stall = { if (it == "XA") gate.await(10, TimeUnit.SECONDS) }
            recorder.replies["XA"] = "TEST busy"
            val closed = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            AnswerController(context, closed, { }).startTest(incoming = true)
            eventually("the arming asked") { recorder.heard.any { it.key == "XA" } }
            closed.cancel()
            val waiting = AnswerController(context, scope, { said += it }, tell = { told += it }, shown = { onIt })
            waiting.readPendingTest()
            gate.countDown()
            eventually("said") { (said + told).any { "still going on" in it } }
            assertEquals(onIt, told.any { "still going on" in it })
            eventually("that arming over") { !testArming.get() }
        }
    }

    /** Waiting for another screen's arming, which armed nothing, and a third
     *  screen's begun before the wait looked again: the awaited one's words
     *  are said as the third begins, not when it ends, and the third is
     *  waited for in turn - its words said here too. The waiting screen runs
     *  on a test dispatcher: its first look is at once, as on the main
     *  thread, and each look after is the test's to make, so the order is
     *  the test's, not the clock's. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun aWaitEndsAtTheNextArmingAndWaitsForThatOneToo() {
        val first = CountDownLatch(1)
        val second = CountDownLatch(1)
        val armings = java.util.concurrent.atomic.AtomicInteger()
        recorder.stall = { if (it == "XA") (if (armings.incrementAndGet() == 1) first else second).await(10, TimeUnit.SECONDS) }
        recorder.replies["XA"] = "TEST no-greeting"
        val closed = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        AnswerController(context, closed, { }).startTest(incoming = true)
        eventually("the first arming asked") { armings.get() == 1 }
        closed.cancel()
        val looks = TestCoroutineScheduler()
        val waitingScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(looks))
        val waiting = AnswerController(context, waitingScope, { said += it })
        val third = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            waiting.readPendingTest()
            first.countDown()
            eventually("the first over") { !testArming.get() }
            // Its reply was read before its stall: the third's is this.
            recorder.replies["XA"] = "TEST busy"
            AnswerController(context, third, { }).startTest(incoming = true)
            eventually("the third asked") { armings.get() == 2 }
            looks.advanceTimeBy(250)
            looks.runCurrent()
            // The first's words come now, while the third is held, not when it ends.
            assertEquals(listOf("the recorder does not have your greeting yet - try again in a moment"), said.toList())
            assertTrue("the third still arming", testArming.get())
            second.countDown()
            eventually("the third over") { !testArming.get() }
            looks.advanceTimeBy(250)
            looks.runCurrent()
            assertEquals(
                listOf("the recorder does not have your greeting yet - try again in a moment", "the last test call is still going on"),
                said.toList(),
            )
        } finally {
            second.countDown()
            third.cancel()
            waitingScope.cancel()
        }
    }

    /** A waiting screen says nothing for an arming that armed: it shows the
     *  test. */
    @Test fun aWaitSaysNothingForAnArmingThatArmed() {
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "XA") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["XA"] = "TEST busy"
        val closed = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        AnswerController(context, closed, { }).startTest(incoming = true)
        eventually("the arming asked") { recorder.heard.any { it.key == "XA" } }
        closed.cancel()
        gate.countDown()
        eventually("that arming over") { !testArming.get() }
        // Refused, and over: now another screen's arming that arms.
        recorder.replies["XA"] = "TEST armed"
        val gate2 = CountDownLatch(1)
        recorder.stall = { if (it == "XA") gate2.await(10, TimeUnit.SECONDS) }
        val closed2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        AnswerController(context, closed2, { }).startTest(incoming = true)
        eventually("the second arming asked") { recorder.heard.count { it.key == "XA" } == 2 }
        closed2.cancel()
        controller.readPendingTest()
        gate2.countDown()
        eventually("shown") { controller.state.value.test == "armed" }
        assertTrue(said.toString(), said.isEmpty())
    }

    /** Why another screen's arming armed nothing is said whatever else is
     *  kept: a question still waiting from an older test does not hide it. */
    @Test fun whyAnArmingArmedNothingIsSaidOverAQuestionStillWaiting() {
        AnswerDiagnostics.noteTestArmed(context, true, 1_000L)
        AnswerDiagnostics.takeArmedTest(context, 1_000L, asking = "2G")
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "XA") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["XA"] = "TEST busy"
        val closed = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        AnswerController(context, closed, { }).startTest(incoming = true)
        eventually("the arming asked") { recorder.heard.any { it.key == "XA" } }
        closed.cancel()
        controller.readPendingTest()
        gate.countDown()
        eventually("told why") { said.isNotEmpty() }
        assertEquals(listOf("the last test call is still going on"), said.toList())
        eventually("the question shown") { controller.state.value.askHeard == "2G" }
    }

    /** A screen opened while another's arming is under way - JemRec closed
     *  and opened again as the recorder armed - shows the test once it is
     *  noted. It read nothing, and showed no test until it next came to the
     *  front. */
    @Test fun aScreenOpenedDuringAnotherScreensArmingShowsTheTest() {
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "XA") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["XA"] = "TEST armed"
        val closed = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val first = AnswerController(context, closed, { said += it })
        first.startTest(incoming = true)
        eventually("the arming asked") { recorder.heard.any { it.key == "XA" } }
        closed.cancel()
        val next = AnswerController(context, scope, { said += it })
        next.readPendingTest()
        assertEquals(null, next.state.value.test)
        gate.countDown()
        eventually("shown") { next.state.value.test == "armed" }
    }

    /** While one window's take is made a greeting of, another's Record and
     *  Delete wait: a take would overwrite the file being read, and the
     *  saving undo the delete. */
    @Test fun anotherWindowWaitsWhileATakeIsMadeAGreeting() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2 * 3))
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "GT") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies["GS"] = "TAKE 1"
        recorder.take = speech()
        val other = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val one = AnswerController(context, scope, { said += it })
            one.startTake()
            eventually("recording") { one.state.value.recordingTake }
            one.stopTake()
            eventually("the take being fetched") { recorder.heard.any { it.key == "GT" } }
            val two = AnswerController(context, other, { said += it })
            two.startTake()
            two.deleteGreeting()
            Thread.sleep(300)
            assertEquals(1, recorder.heard.count { it.key == "GR" })
            assertTrue(Greeting.present(context))
            gate.countDown()
            eventually("made") { Greeting.making.value == null && !one.state.value.processingTake }
        } finally {
            gate.countDown()
            other.cancel()
        }
    }

    /** The hold after an unanswered Stop is timed on a clock that only goes
     *  forward: on the wall clock, set back mid-take, it lasted that much
     *  longer, and every playing in the app was refused meanwhile. */
    @Test fun aTakesHoldIsTimedOnAClockThatOnlyGoesForward() {
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies.remove("GS")
        val now = java.util.concurrent.atomic.AtomicLong(1_000)
        val screen = AnswerController(context, scope, { said += it }, takeLimitMs = 30_000, clock = { now.get() })
        screen.startTake()
        eventually("recording") { screen.state.value.recordingTake }
        // All but half a second of its limit gone, on that clock.
        now.addAndGet(29_500)
        screen.left()
        eventually("the stop asked") { recorder.heard.any { it.key == "GS" } }
        eventually("let go at the limit") { !Greeting.takeListening }
    }

    /** Closed mid-preview: its player is stopped and let go, not only
     *  marked stopped - played on to its end, it was never released. */
    @Test fun closingStopsAndReleasesThePreview() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2 * 10))
        val made = java.util.concurrent.atomic.AtomicReference<AudioTrack?>()
        val screen = AnswerController(context, scope, { said += it }, previewOf = { pcm -> Greeting.preview(pcm).also { made.set(it) } })
        screen.togglePreview()
        eventually("playing") { screen.state.value.playing }
        val track = made.get()!!
        assertEquals(AudioTrack.PLAYSTATE_PLAYING, track.playState)
        screen.close()
        assertFalse(screen.state.value.playing)
        assertEquals(AudioTrack.PLAYSTATE_STOPPED, track.playState)
        assertEquals("let go", AudioTrack.STATE_UNINITIALIZED, track.state)
    }

    /** The preview's scope ended mid-preview, with no stop asked: its
     *  player is let go all the same, and it is not shown playing. Ended
     *  so, or stopped between its start's check and its player being kept,
     *  the track played on to its end, never released. */
    @Test fun aPreviewCutShortLetsItsPlayerGo() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2 * 10))
        val made = java.util.concurrent.atomic.AtomicReference<AudioTrack?>()
        val screenScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val screen = AnswerController(context, screenScope, { said += it }, previewOf = { pcm -> Greeting.preview(pcm).also { made.set(it) } })
        screen.togglePreview()
        eventually("playing") { screen.state.value.playing }
        screenScope.cancel()
        eventually("let go") { made.get()!!.state == AudioTrack.STATE_UNINITIALIZED }
        assertFalse(screen.state.value.playing)
    }

    /** A take begun in one window stops the greeting's preview playing in
     *  another: it played on under the take, into the new greeting. */
    @Test fun aTakeStopsAPreviewInAnotherWindow() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2 * 10))
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies["GS"] = "TAKE 0"
        val made = java.util.concurrent.atomic.AtomicReference<AudioTrack?>()
        val other = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val playing = AnswerController(context, other, { said += it }, previewOf = { pcm -> Greeting.preview(pcm).also { made.set(it) } })
            playing.togglePreview()
            eventually("playing") { playing.state.value.playing }
            controller.startTake()
            assertFalse("stopped", playing.state.value.playing)
            assertEquals("let go", AudioTrack.STATE_UNINITIALIZED, made.get()!!.state)
        } finally {
            other.cancel()
        }
    }

    /** A preview whose player is being made as another window's take
     *  begins does not start: the take's stop came before it played. */
    @Test fun aPreviewMadeAsATakeBeginsDoesNotStart() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2 * 10))
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies["GS"] = "TAKE 0"
        val making = CountDownLatch(1)
        val made = CountDownLatch(1)
        val track = java.util.concurrent.atomic.AtomicReference<AudioTrack?>()
        val other = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val previewing = AnswerController(context, other, { said += it }, previewOf = { pcm ->
                making.countDown()
                made.await(5, TimeUnit.SECONDS)
                Greeting.preview(pcm).also { track.set(it) }
            })
            previewing.togglePreview()
            assertTrue(making.await(5, TimeUnit.SECONDS))
            controller.startTake()
            made.countDown()
            eventually("its player made") { track.get() != null }
            Thread.sleep(300)
            assertFalse("not started", previewing.state.value.playing)
            assertEquals("let go", AudioTrack.STATE_UNINITIALIZED, track.get()!!.state)
        } finally {
            other.cancel()
        }
    }

    /** One preview at a time for the whole process, as within a screen: a
     *  second window's stops the first's, which played on under it. */
    @Test fun aPreviewInAnotherWindowStopsTheFirst() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2 * 10))
        val other = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val one = AnswerController(context, scope, { said += it })
            val two = AnswerController(context, other, { said += it })
            one.togglePreview()
            eventually("the first playing") { one.state.value.playing }
            two.togglePreview()
            eventually("the second playing") { two.state.value.playing }
            assertFalse(one.state.value.playing)
        } finally {
            other.cancel()
        }
    }

    /** A hold left from an earlier take - its stop unanswered, a later stop
     *  answered - is not let go in the middle of a later take: the greeting
     *  would be previewed into it. */
    @Test fun anEarlierTakesHoldLeavesALaterOne() {
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies.remove("GS")
        // The second stop is answered: the recorder back.
        recorder.after = { key -> if (key == "GS") recorder.replies["GS"] = "TAKE 0" }
        val screen = AnswerController(context, scope, { said += it }, takeLimitMs = 2_000)
        screen.startTake()
        eventually("recording") { screen.state.value.recordingTake }
        screen.stopTake()
        eventually("processed") { !screen.state.value.processingTake }
        screen.close()
        eventually("the second stop answered") { !screen.state.value.takeListening }
        screen.startTake()
        eventually("the next take recording") { screen.state.value.recordingTake }
        Thread.sleep(3_000)
        assertTrue(screen.state.value.takeListening)
    }

    /** Left while the recorder was asked to start: stopped once it has
     *  started, as a stop sent first was lost to the start. */
    @Test fun leftWhileStartingItIsStoppedOnceStarted() {
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "GR") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies["GS"] = "TAKE 0"
        val screen = AnswerController(context, scope, { said += it })
        screen.startTake()
        eventually("asked") { recorder.heard.any { it.key == "GR" } }
        screen.left()
        Thread.sleep(300)
        assertFalse("no stop before the start", recorder.heard.any { it.key == "GS" })
        gate.countDown()
        eventually("stopped once started") { recorder.heard.any { it.key == "GS" } }
        assertFalse(screen.state.value.recordingTake)
        assertTrue(said.toString(), said.any { "not kept" in it })
    }

    /** Left after the take was made the greeting - its stop unanswered, the
     *  microphone held: nothing is said of a take "not kept". */
    @Test fun leftAfterTheTakeWasKeptSaysNoneWasLost() {
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies.remove("GS")
        val rate = Greeting.RATE
        recorder.take = ShortArray(rate * 3) { i ->
            if (i in rate / 2 until rate * 5 / 2) (5000 * kotlin.math.sin(2 * Math.PI * 220 * i / rate)).toInt().toShort() else 0
        }.let { samples ->
            java.nio.ByteBuffer.allocate(samples.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply { samples.forEach { putShort(it) } }.array()
        }
        val screen = AnswerController(context, scope, { said += it })
        screen.startTake()
        eventually("recording") { screen.state.value.recordingTake }
        screen.stopTake()
        eventually("kept") { screen.state.value.greetingSeconds != null && !screen.state.value.processingTake }
        assertTrue(screen.state.value.takeListening)
        screen.left()
        Thread.sleep(300)
        assertFalse(said.toString(), said.any { "not kept" in it })
    }

    /** Leaving the screen stops the greeting's preview. */
    @Test fun leavingTheScreenStopsThePreview() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2 * 10))
        val screen = AnswerController(context, scope, { said += it })
        screen.togglePreview()
        eventually("playing") { screen.state.value.playing }
        screen.left()
        assertFalse(screen.state.value.playing)
    }

    /** A take whose upload failed is told once: the settings sent after it
     *  fail too, and are only logged. */
    @Test fun aTakeNotUploadedIsToldOnce() {
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies["GS"] = "TAKE 1"
        recorder.replies.remove("N")
        val rate = Greeting.RATE
        recorder.take = ShortArray(rate * 3) { i ->
            if (i in rate / 2 until rate * 5 / 2) (5000 * kotlin.math.sin(2 * Math.PI * 220 * i / rate)).toInt().toShort() else 0
        }.let { samples ->
            java.nio.ByteBuffer.allocate(samples.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply { samples.forEach { putShort(it) } }.array()
        }
        val told = CopyOnWriteArrayList<String>()
        val screen = AnswerController(context, scope, { said += it }, tell = { told += it })
        screen.startTake()
        eventually("recording") { screen.state.value.recordingTake }
        screen.stopTake()
        eventually("logged") { said.any { "pick up the answering machine" in it } }
        assertEquals(listOf("the recorder will get the new greeting once the answering machine is on"), told.toList())
    }

    /** A delete the recorder missed is said: it answered calls with the
     *  deleted greeting, without a word, until its next start. */
    @Test fun aDeleteTheRecorderMissedIsSaid() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2 * 3))
        recorder.close()
        val told = CopyOnWriteArrayList<String>()
        val screen = AnswerController(context, scope, { said += it }, tell = { told += it })
        screen.deleteGreeting()
        eventually("told") { told.any { "drop the greeting ${com.jemcik.jemrec.recorder.SettingsSync.NEXT_CHECK}" in it } }
    }

    /** A setting that did not reach the recorder is told on this screen, and
     *  only logged over another (tracking switched off in Settings turns the
     *  machine off from there). */
    @Test fun aSettingNotSentIsToldOnItsScreenOnly() {
        recorder.close()
        for (onIt in listOf(false, true)) {
            said.clear()
            val told = CopyOnWriteArrayList<String>()
            val screen = AnswerController(context, scope, { said += it }, tell = { told += it }, shown = { onIt })
            screen.setEnabled(false)
            eventually("said") { (said + told).any { "pick up the answering machine" in it } }
            assertEquals(onIt, told.any { "pick up the answering machine" in it })
        }
    }

    /** The screen gone while Record waits for the recorder's yes: told to
     *  stop all the same, where it was not. */
    @Test fun aTakeAskedForIsStoppedWithTheScreen() {
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "GR") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies["GS"] = "TAKE 0"
        val screen = AnswerController(context, scope, { said += it })
        screen.startTake()
        eventually("asked") { recorder.heard.any { it.key == "GR" } }
        screen.close()
        eventually("told to stop") { recorder.heard.any { it.key == "GS" } }
        gate.countDown()
    }

    /** The screen gone with Stop not yet answered: told to stop again from a
     *  scope that outlives it, which the take's own hold shrugs off. */
    @Test fun aTakeBeingStoppedIsStoppedWithTheScreen() {
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "GS") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies["GS"] = "TAKE 0"
        val screen = AnswerController(context, scope, { said += it })
        screen.startTake()
        eventually("recording") { screen.state.value.recordingTake }
        screen.stopTake()
        eventually("the stop asked") { recorder.heard.any { it.key == "GS" } }
        screen.close()
        eventually("asked again") { recorder.heard.count { it.key == "GS" } >= 2 }
        gate.countDown()
    }

    /** A take recording takes no preview either: the row's tap is gone then,
     *  but one landing as the recorder said yes still reached the greeting. */
    @Test fun noPreviewWhileATakeRecords() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2 * 3))
        recorder.replies["GR"] = "TAKE recording"
        val made = java.util.concurrent.atomic.AtomicInteger()
        val screen = AnswerController(context, scope, { said += it }, previewOf = { pcm -> made.incrementAndGet(); Greeting.preview(pcm) })
        screen.startTake()
        eventually("recording") { screen.state.value.recordingTake }
        screen.togglePreview()
        Thread.sleep(500)
        assertEquals(0, made.get())
    }

    /** A take stopped and being made a greeting of: Delete then was undone
     *  when the new greeting was saved, the machine left off. It is refused
     *  meanwhile (and greyed), as Record is. */
    @Test fun noDeleteWhileATakeIsProcessed() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2 * 3))
        com.jemcik.jemrec.answering.AnsweringMachine.setEnabled(context, true)
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "GS") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies["GS"] = "TAKE 0"
        val screen = AnswerController(context, scope, { said += it })
        screen.startTake()
        eventually("recording") { screen.state.value.recordingTake }
        screen.stopTake()
        assertTrue(screen.state.value.processingTake)
        screen.deleteGreeting()
        assertTrue(Greeting.present(context))
        assertTrue(com.jemcik.jemrec.answering.AnsweringMachine.enabled(context))
        gate.countDown()
        eventually("processed") { !screen.state.value.processingTake }
    }

    /** The old greeting's preview, played while the new take was made one,
     *  ends as the new greeting is saved: the row tells of the new one, and
     *  said "Playing" over the old. */
    @Test fun aPreviewOfTheOldGreetingEndsWhenTheNewIsSaved() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2 * 20))
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "GT") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies["GS"] = "TAKE 1"
        // Half a second of room, two of speech, half a second of room.
        val rate = Greeting.RATE
        recorder.take = ShortArray(rate * 3) { i ->
            if (i in rate / 2 until rate * 5 / 2) (5000 * kotlin.math.sin(2 * Math.PI * 220 * i / rate)).toInt().toShort() else 0
        }.let { samples ->
            java.nio.ByteBuffer.allocate(samples.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply { samples.forEach { putShort(it) } }.array()
        }
        val screen = AnswerController(context, scope, { said += it })
        screen.startTake()
        eventually("recording") { screen.state.value.recordingTake }
        screen.stopTake()
        eventually("the take being fetched") { recorder.heard.any { it.key == "GT" } }
        screen.togglePreview()
        eventually("the old one playing") { screen.state.value.playing }
        gate.countDown()
        eventually("the new one saved") { (screen.state.value.greetingSeconds ?: 20.0) < 10.0 }
        assertFalse(screen.state.value.playing)
    }

    /** What answers a tap is told - a snackbar as well as the log's line;
     *  the checks run on opening are only logged: told, they were a snackbar
     *  on every opening and every turn of the phone while the recorder was
     *  down. */
    @Test fun theChecksAreToldWhenTappedAndOnlyLoggedOnOpening() {
        val told = CopyOnWriteArrayList<String>()
        val screen = AnswerController(context, scope, { said += it }, tell = { told += it })
        screen.opened()
        eventually("the checks run") { said.any { "checks need the recorder" in it } }
        assertFalse(told.toString(), told.any { "checks need the recorder" in it })
        eventually("the checks done") { !screen.state.value.checking }
        screen.runChecks()
        eventually("told") { told.any { "checks need the recorder" in it } }
    }

    /** A test call's ending is told on its screen, and only logged over
     *  another: a watch runs on while the user is elsewhere in JemRec. */
    @Test fun aTestEndingIsToldOnlyOnItsScreen() {
        recorder.replies["XR"] = "RESULT 1 state=armed"
        for (onIt in listOf(false, true)) {
            said.clear()
            val told = CopyOnWriteArrayList<String>()
            AnswerDiagnostics.noteTestArmed(context, true, System.currentTimeMillis() - 10 * 60_000L)
            val screen = AnswerController(context, scope, { said += it }, tell = { told += it }, shown = { onIt })
            screen.opened()
            eventually("ended") { said.any { "no test call came" in it } || told.any { "no test call came" in it } }
            assertEquals(onIt, told.any { "no test call came" in it })
        }
    }

    /** The carrier's answer to Wait 30 seconds, in words: until 0.30 its own
     *  words were said - "null", "error 3", "unchanged off 0". */
    @Test fun theCarriersAnswerIsSaidInWords() {
        assertNull(controller.carrierRefusal("set on 30 *8250"))
        assertEquals("no answer came from the recorder; ask your carrier again to see if it took", controller.carrierRefusal(null))
        assertEquals("your carrier's voicemail is off, so there was nothing to change", controller.carrierRefusal("unchanged off 0"))
        assertEquals("your carrier did not say when its voicemail answers, so nothing was changed", controller.carrierRefusal("unchanged none"))
        assertEquals("the phone's forwarding could not be read, so nothing was changed", controller.carrierRefusal("unchanged error 2"))
        assertEquals("no answer came in time", controller.carrierRefusal("error timeout"))
        // Not the carrier's doing: the phone's own setting, or the phone not
        // letting the recorder ask.
        assertEquals("the phone's fixed dialing numbers did not allow the change", controller.carrierRefusal("error 2"))
        assertEquals("the recorder could not make the change on this phone", controller.carrierRefusal("error InvocationTargetException"))
        assertEquals("the recorder could not make the change on this phone", controller.carrierRefusal("error no-telephony"))
        assertEquals("this phone or carrier does not take this change", controller.carrierRefusal("error 3"))
        assertEquals("the change did not go through, and no reason was given", controller.carrierRefusal("error 1"))
    }

    /** A take starting - the recorder asked, not yet recording - takes no
     *  preview: the greeting played over the loudspeaker into the new take. */
    @Test fun noPreviewWhileATakeStarts() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2 * 3))
        val gate = CountDownLatch(1)
        recorder.stall = { if (it == "GR") gate.await(10, TimeUnit.SECONDS) }
        recorder.replies["GR"] = "TAKE recording"
        val made = java.util.concurrent.atomic.AtomicInteger()
        val screen = AnswerController(context, scope, { said += it }, previewOf = { pcm -> made.incrementAndGet(); Greeting.preview(pcm) })
        screen.startTake()
        eventually("the take asked") { recorder.heard.any { it.key == "GR" } }
        screen.togglePreview()
        Thread.sleep(500)
        assertEquals(0, made.get())
        assertFalse(screen.state.value.playing)
        gate.countDown()
    }

    /** Two taps on the greeting quicker than its file is read: one preview.
     *  Two were made, and the first - no longer the screen's - played on
     *  under the second and was never let go. */
    @Test fun twoQuickTapsMakeOnePreview() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2 * 3))
        val made = java.util.concurrent.atomic.AtomicInteger()
        val screen = AnswerController(context, scope, { said += it }, previewOf = { pcm -> made.incrementAndGet(); Greeting.preview(pcm) })
        screen.togglePreview()
        screen.togglePreview()
        eventually("playing") { screen.state.value.playing }
        Thread.sleep(300)
        assertEquals(1, made.get())
    }

    /** The greeting, unreadable as its preview starts - gone between the look
     *  and the read, say: no preview, and nothing thrown. */
    @Test fun aGreetingThatCannotBeReadIsNotPreviewed() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2))
        val file = Greeting.file(context)
        assertTrue(file.setReadable(false))
        val thrown = CopyOnWriteArrayList<Throwable>()
        val watched = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, t -> thrown += t })
        try {
            val screen = AnswerController(context, watched, { said += it })
            screen.togglePreview()
            Thread.sleep(500)
            assertEquals(emptyList<Throwable>(), thrown.toList())
            assertFalse(screen.state.value.playing)
        } finally {
            watched.cancel()
            file.setReadable(true)
        }
    }

    /** Two screens watching one test as its result comes: the one that does
     *  not act on it shows the question the other asks. */
    @Test fun bothScreensWatchingShowTheQuestion() {
        AnswerDiagnostics.noteTestArmed(context, true, System.currentTimeMillis() + 60_000L)
        recorder.replies["XR"] = "RESULT 1 state=armed"
        val other = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val one = opened(scope)
            val two = opened(other)
            eventually("both watching") { recorder.heard.count { it.key == "XR" } >= 2 }
            recorder.replies["XR"] = passed
            eventually("both asking") { one.state.value.askHeard == "2G" && two.state.value.askHeard == "2G" }
        } finally {
            other.cancel()
        }
    }

    /** Only the test it watched is taken: a newer one, armed meanwhile, is
     *  the newer watch's. */
    @Test fun aWatchTakesOnlyItsOwnTest() {
        AnswerDiagnostics.noteTestArmed(context, true, 1_000L)
        assertFalse(AnswerDiagnostics.takeArmedTest(context, until = 2_000L, asking = null))
        assertTrue(AnswerDiagnostics.pendingTest(context) is AnswerDiagnostics.PendingTest.Armed)
        assertTrue(AnswerDiagnostics.takeArmedTest(context, until = 1_000L, asking = null))
        assertNull(AnswerDiagnostics.pendingTest(context))
    }

    /** "Did they hear it?" on two screens: answered on one, the other's
     *  answer changes nothing. */
    @Test fun theQuestionIsAnsweredOnce() {
        AnswerDiagnostics.noteTestArmed(context, true, System.currentTimeMillis() + 60_000L)
        recorder.replies["XR"] = passed
        val one = opened(scope)
        eventually("asked") { one.state.value.askHeard == "2G" }
        val other = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val two = opened(other)
            eventually("asked there too") { two.state.value.askHeard == "2G" }
            one.heard("2G", heard = false)
            assertEquals(AnswerDiagnostics.Verdict.FAILS, AnswerDiagnostics.results(context)["2G"])
            // Answered there: the other screen's answer changes nothing ...
            two.heard("2G", heard = true)
            assertEquals(AnswerDiagnostics.Verdict.FAILS, AnswerDiagnostics.results(context)["2G"])
        } finally {
            other.cancel()
        }
    }

    /** ...and a screen still asking, opened again after the answer came on
     *  another, asks no more. */
    @Test fun aQuestionAnsweredElsewhereLeavesTheScreen() {
        AnswerDiagnostics.noteTestArmed(context, true, System.currentTimeMillis() + 60_000L)
        recorder.replies["XR"] = passed
        val one = opened(scope)
        eventually("asked") { one.state.value.askHeard == "2G" }
        val other = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val two = opened(other)
            eventually("asked there too") { two.state.value.askHeard == "2G" }
            one.heard("2G", heard = true)
            two.opened()
            assertNull(two.state.value.askHeard)
        } finally {
            other.cancel()
        }
    }

    /** Put aside, the question is not asked again on the next opening. */
    @Test fun theQuestionPutAsideIsNotAskedAgain() {
        AnswerDiagnostics.noteTestArmed(context, true, System.currentTimeMillis() + 60_000L)
        recorder.replies["XR"] = passed
        val one = opened(scope)
        eventually("asked") { one.state.value.askHeard == "2G" }
        one.dismissHeard()
        val other = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val next = opened(other)
            Thread.sleep(300)
            assertNull(next.state.value.askHeard)
        } finally {
            other.cancel()
        }
    }

    /** Android's audio mode, as a call sets it. */
    private fun mode(mode: Int) {
        context.getSystemService(AudioManager::class.java).mode = mode
    }

    /** A take refused for a call (the recorder's "TAKE call", 1.13.1) with a
     *  call up: said as the call's, not as a recorder down. */
    @Test fun aTakeRefusedForACallSaysTheCall() {
        recorder.replies["GR"] = "TAKE call"
        mode(AudioManager.MODE_IN_CALL)
        val screen = AnswerController(context, scope, { said += it })
        screen.startTake()
        eventually("the refusal said") { screen.state.value.greetingProblem?.startsWith("Not during a call") == true }
        assertFalse(screen.state.value.recordingTake)
    }

    /** Refused for a call with none on the phone: the recorder believes in
     *  one that is over, and the screen says so. */
    @Test fun aTakeRefusedForACallThatIsNotThereSaysTheRecorderBelievesOne() {
        recorder.replies["GR"] = "TAKE call"
        mode(AudioManager.MODE_NORMAL)
        val screen = AnswerController(context, scope, { said += it })
        screen.startTake()
        eventually("the refusal said") {
            screen.state.value.greetingProblem?.startsWith("The recorder thinks a call is still going on") == true
        }
    }

    /** Refused as busy: as before, the recorder's own trouble. */
    @Test fun aTakeRefusedAsBusySaysTheRecorder() {
        recorder.replies["GR"] = "TAKE busy"
        val screen = AnswerController(context, scope, { said += it })
        screen.startTake()
        eventually("the refusal said") {
            screen.state.value.greetingProblem == "The recorder could not start recording. Is it running?"
        }
    }

    /** A call that comes up while a take records: stopped on the recorder,
     *  never fetched or made a greeting - one cut off mid-word would have
     *  replaced the greeting callers hear (1.13.1's review). */
    @Test fun aTakeStoppedByACallIsNotKept() {
        recorder.replies["GR"] = "TAKE recording"
        recorder.replies["GS"] = "TAKE 96000"
        val screen = AnswerController(context, scope, { said += it })
        screen.startTake()
        eventually("recording") { screen.state.value.recordingTake }
        mode(AudioManager.MODE_IN_CALL)
        eventually("stopped for the call") {
            !screen.state.value.recordingTake &&
                screen.state.value.greetingProblem?.startsWith("The take stopped for a call") == true
        }
        eventually("stopped on the recorder") { recorder.heard.any { it.key == "GS" } }
        Thread.sleep(500)
        assertFalse("the take was fetched", recorder.heard.any { it.key == "GT" })
        assertFalse(screen.state.value.processingTake)
    }

    /** A ring's mode, which another app can leave set, is no call: the take
     *  records on (DaemonLauncher.callUp; review round 2). */
    @Test fun aRingsModeDoesNotStopATake() {
        recorder.replies["GR"] = "TAKE recording"
        val screen = AnswerController(context, scope, { said += it })
        screen.startTake()
        eventually("recording") { screen.state.value.recordingTake }
        mode(AudioManager.MODE_RINGTONE)
        Thread.sleep(1_200)
        assertTrue(screen.state.value.recordingTake)
        assertFalse(recorder.heard.any { it.key == "GS" })
    }
}
