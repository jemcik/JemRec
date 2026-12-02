package com.jemcik.jemrec.recorder

import com.jemcik.jemrec.capture.FakeRecorder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * The three answers of an apps'-calls picture (DaemonClient.appCalls): true
 * taken, false refused, null with no answer - and a hang-up after the
 * command is no answer. A recorder that dies on the command hangs up; counted
 * a refusal, AppCalls stopped telling the recorder brought back for half a
 * minute (review round 3, 2026-12-02). One too old for the command hangs up
 * too, and its pong already says it takes none (AppCalls asks it on a null).
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class AppCallsPushTest {

    private val context = RuntimeEnvironment.getApplication()

    private fun push() = runBlocking { DaemonClient.appCalls(context, 1, 0, 1, 123_456L) }

    @Test fun takenIsTrue() {
        FakeRecorder(context).apply { replies["a"] = "APPCALLS 1 0 1" }.use { recorder ->
            assertEquals(true, push())
            assertEquals("the picture as sent", listOf(1, 0, 1), recorder.heard.single { it.key == "a" }.payload.take(3).map { it.toInt() })
        }
    }

    @Test fun anotherReplyIsARefusal() {
        FakeRecorder(context).apply { replies["a"] = "NO" }.use {
            assertFalse(push()!!)
        }
    }

    @Test fun aHangUpAfterTheCommandIsNoAnswer() {
        FakeRecorder(context).use { recorder ->
            assertTrue("no reply set: the fake hangs up", "a" !in recorder.replies)
            assertNull(push())
            assertTrue("it heard the command", recorder.heard.any { it.key == "a" })
        }
    }

    @Test fun noRecorderIsNoAnswer() {
        assertNull(push())
    }
}
