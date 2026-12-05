package com.jemcik.jemrec.recorder

import com.jemcik.jemrec.capture.FakeRecorder
import com.jemcik.jemrec.recordings.QualitySetting
import com.jemcik.jemrec.recordings.RecordingQuality
import com.jemcik.jemrec.ui.Action
import com.jemcik.jemrec.ui.ActionLog
import com.jemcik.jemrec.ui.Actions
import com.jemcik.jemrec.ui.AnswerController
import com.jemcik.jemrec.ui.UiState
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * The settings' sends one at a time, each value read inside (DaemonClient's
 * settingSends): a revive sending one again (SettingsSync) and the user's own
 * change at once could reach the recorder in the other order, the older value
 * last (1.14's review round 1, A L1). Held at the recorder, a send keeps the
 * next from reaching it until it is done.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class SettingSendsTest {

    private val context = RuntimeEnvironment.getApplication()

    private fun FakeRecorder.settings() = heard.filter { it.key in setOf("Z", "V") }

    /** The first quality send held at the recorder; the user's change sent
     *  meanwhile reaches it after, with the value read then. */
    @Test fun aChangeMeanwhileIsSentAfterWithItsOwnValue() {
        FakeRecorder(context).use { recorder ->
            val held = CountDownLatch(1)
            val release = CountDownLatch(1)
            recorder.stall = { key -> if (key == "Z" && held.count > 0) { held.countDown(); release.await(10, TimeUnit.SECONDS) } }
            QualitySetting.set(context, RecordingQuality.HIGH)
            runBlocking {
                val first = async(Dispatchers.IO) { DaemonClient.setQuality(context) }
                assertTrue("the first send reached the recorder", held.await(5, TimeUnit.SECONDS))
                QualitySetting.set(context, RecordingQuality.SMALLEST)
                val second = async(Dispatchers.IO) { DaemonClient.setQuality(context) }
                Thread.sleep(300)
                assertEquals("the second waits", 1, recorder.settings().size)
                release.countDown()
                assertTrue(first.await())
                assertTrue(second.await())
            }
            val sent = recorder.settings().map { String(it.payload) }
            assertEquals(listOf("64000", "24000"), sent)
        }
    }

    /** One lock for all of them: a messenger list waits behind a quality
     *  send too. */
    @Test fun oneSettingWaitsBehindAnother() {
        FakeRecorder(context).use { recorder ->
            val held = CountDownLatch(1)
            val release = CountDownLatch(1)
            recorder.stall = { key -> if (key == "Z" && held.count > 0) { held.countDown(); release.await(10, TimeUnit.SECONDS) } }
            runBlocking {
                val first = async(Dispatchers.IO) { DaemonClient.setQuality(context) }
                assertTrue(held.await(5, TimeUnit.SECONDS))
                val second = async(Dispatchers.IO) { DaemonClient.setVoipApps(context) }
                Thread.sleep(300)
                assertEquals(listOf("Z"), recorder.settings().map { it.key })
                release.countDown()
                assertTrue(first.await())
                assertTrue(second.await())
            }
            assertEquals(listOf("Z", "V"), recorder.settings().map { it.key })
        }
    }

    /** A setting changed in Settings while a revive's send holds the lock,
     *  and JemRec closed from Recents meanwhile: the send that waited is
     *  still made (Action.TELL_RECORDER outlives the screen; 1.14's review
     *  round 2, A L1). In the screen's scope it went with it. */
    @Test fun aSettingsSendWaitingWhenTheScreenGoesIsStillMade() {
        FakeRecorder(context).use { recorder ->
            val held = CountDownLatch(1)
            val release = CountDownLatch(1)
            recorder.stall = { key -> if (key == "Z" && held.count > 0) { held.countDown(); release.await(10, TimeUnit.SECONDS) } }
            val screen = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val outliving = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val state = MutableStateFlow(UiState())
            val actions = Actions(state, screen, ActionLog(state), outliving)
            runBlocking {
                val revive = async(Dispatchers.IO) { DaemonClient.setQuality(context) }
                assertTrue(held.await(5, TimeUnit.SECONDS))
                actions.run(Action.TELL_RECORDER) { DaemonClient.setVoipApps(context) }
                Thread.sleep(300)
                screen.cancel()
                release.countDown()
                assertTrue(revive.await())
                withTimeout(10_000) { outliving.coroutineContext.job.children.forEach { it.join() } }
            }
            assertEquals(listOf("Z", "V"), recorder.settings().map { it.key })
        }
    }

    /** The same for the answering machine's screen: its push waited behind
     *  another send, the screen gone meanwhile, and the recorder still told. */
    @Test fun anAnsweringPushWaitingWhenTheScreenGoesIsStillMade() {
        FakeRecorder(context).use { recorder ->
            val held = CountDownLatch(1)
            val release = CountDownLatch(1)
            recorder.stall = { key -> if (key == "Z" && held.count > 0) { held.countDown(); release.await(10, TimeUnit.SECONDS) } }
            val screen = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            runBlocking {
                val revive = async(Dispatchers.IO) { DaemonClient.setQuality(context) }
                assertTrue(held.await(5, TimeUnit.SECONDS))
                AnswerController(context, screen, {}).setLongest(60)
                Thread.sleep(300)
                screen.cancel()
                release.countDown()
                assertTrue(revive.await())
            }
            val deadline = System.nanoTime() + 10_000_000_000L
            while (recorder.heard.none { it.key == "N" } && System.nanoTime() < deadline) Thread.sleep(20)
            assertTrue("the machine's settings sent", recorder.heard.any { it.key == "N" })
        }
    }
}
