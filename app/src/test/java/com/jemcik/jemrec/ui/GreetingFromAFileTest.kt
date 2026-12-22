package com.jemcik.jemrec.ui

import android.net.Uri
import com.jemcik.jemrec.answering.AnsweringMachine
import com.jemcik.jemrec.answering.Greeting
import com.jemcik.jemrec.answering.GreetingFile
import com.jemcik.jemrec.capture.CaptureDaemon
import com.jemcik.jemrec.capture.FakeRecorder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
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
import java.util.concurrent.CopyOnWriteArrayList

/**
 * An audio file picked as the greeting (AnswerController.useFile): saved and
 * sent as a take is, or refused with the old greeting still there. And the
 * beep, as the app tells the recorder of it.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class GreetingFromAFileTest {

    private val context = RuntimeEnvironment.getApplication()
    private val recorder = FakeRecorder(context).apply {
        replies["N"] = "ANSWER 1,60,music"
        replies["GP"] = "GREETING ${NEW.size}"
        replies["Y"] = "GO ARMED"
        replies["XA"] = "TEST armed"
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val said = CopyOnWriteArrayList<String>()
    private val picked = Uri.parse("content://documents/greeting.mp3")

    /** What the picked file is read as, once the test says. */
    private val read = CompletableDeferred<GreetingFile.Read>()

    private fun screen(on: CoroutineScope = scope) =
        AnswerController(context, on, { said += it }, readFile = { read.await() })

    private fun made(take: Greeting.Take) = GreetingFile.Read.Made(take)

    @After fun closeAll() {
        scope.cancel()
        recorder.close()
        eventually("nothing left past the screen") {
            AnswerController.outliving.coroutineContext.job.run { cancelChildren(); children.all { it.isCompleted } }
        }
        Greeting.letGoOfAnyTake()
    }

    private fun eventually(what: String, done: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!done()) {
            if (System.nanoTime() > deadline) fail("never happened: $what")
            Thread.sleep(10)
        }
    }

    @Test fun aFileBecomesTheGreetingAndIsSent() {
        Greeting.save(context, OLD)
        val screen = screen()
        screen.useFile(picked)
        assertTrue(screen.state.value.readingFile)
        assertTrue("held against a take", Greeting.making.value != null)
        read.complete(made(Greeting.Take.Usable(NEW, 4.0)))
        eventually("read") { !screen.state.value.readingFile }
        assertArrayEquals(NEW, Greeting.file(context).readBytes())
        assertArrayEquals(NEW, recorder.heard.single { it.key == "GP" }.payload.drop(1).toByteArray())
        assertEquals(4.0, screen.state.value.greetingSeconds!!, 0.0)
        assertNull(screen.state.value.greetingProblem)
        assertNull("let go", Greeting.making.value)
    }

    /** Every way a file is no greeting: said on the row, and the greeting
     *  there was is what callers go on hearing. */
    @Test fun aFileRefusedSaysWhyAndLeavesTheGreeting() {
        Greeting.save(context, OLD)
        val reasons = mapOf(
            made(Greeting.Take.Silent) to "Nothing can be heard in that file.",
            made(Greeting.Take.TooShort) to "That file is too short for a greeting.",
            made(Greeting.Take.TooLong) to "That file is longer than 30 seconds.",
            GreetingFile.Read.NotAudio to "This phone cannot play that file. Try an MP3 or WAV.",
            GreetingFile.Read.TooBig to "That file is too big: a greeting is 30 seconds at most.",
            GreetingFile.Read.Unreadable to "That file could not be read. Copy it to the phone and try again.",
            GreetingFile.Read.NoRoom to "The greeting could not be saved. Is the phone's storage full?",
        )
        for ((read, words) in reasons) {
            val screen = AnswerController(context, scope, { said += it }, readFile = { read })
            screen.useFile(picked)
            eventually("read: $read") { !screen.state.value.readingFile }
            assertEquals(words, screen.state.value.greetingProblem)
            assertArrayEquals("$read", OLD, Greeting.file(context).readBytes())
        }
        assertFalse("nothing sent", recorder.heard.any { it.key == "GP" })
    }

    /** No recorder: saved, and the user told when it gets it. */
    @Test fun withNoRecorderItIsSavedAndToldOf() {
        recorder.close()
        val told = CopyOnWriteArrayList<String>()
        val screen = AnswerController(context, scope, { said += it }, tell = { told += it }, readFile = { read.await() })
        screen.useFile(picked)
        read.complete(made(Greeting.Take.Usable(NEW, 4.0)))
        eventually("read") { !screen.state.value.readingFile }
        assertArrayEquals(NEW, Greeting.file(context).readBytes())
        assertEquals(listOf("the recorder will get the new greeting once the answering machine is on"), told)
    }

    /** A file as long as the greeting there was, picked with the recorder
     *  stopped: the recorder that starts next has the old one, and is sent
     *  the new. By the length alone, as until 1.22, the old one was taken for
     *  it, and callers would have gone on hearing that. */
    @Test fun aFileAsLongAsTheOldGreetingReachesTheRecorderStartedAfter() {
        val old = ByteArray(NEW.size) { 1 }
        Greeting.save(context, old)
        recorder.close()
        val screen = screen()
        screen.useFile(picked)
        read.complete(made(Greeting.Take.Usable(NEW, 4.0)))
        eventually("read") { !screen.state.value.readingFile }
        assertEquals(Greeting.idOf(old).bytes, Greeting.id(context).bytes)
        FakeRecorder(context).use { started ->
            started.replies["GQ"] = "GREETING ${old.size} ${Greeting.idOf(old).sum}"
            started.replies["GP"] = "GREETING ${NEW.size} ${Greeting.idOf(NEW).sum}"
            assertTrue(runBlocking { CaptureDaemon.syncGreeting(context) })
            assertArrayEquals(NEW, started.heard.single { it.key == "GP" }.payload.drop(1).toByteArray())
        }
    }

    /** What the recorder says it has, and whether it is sent the app's: not
     *  the same one again; one before 1.22, which says the length alone, is
     *  gone by that. Nor one the app cannot read, of the same length. */
    @Test fun theRecorderIsSentAGreetingItDoesNotHave() {
        Greeting.save(context, NEW)
        val same = Greeting.idOf(NEW).sum
        for ((has, sent) in listOf(
            "GREETING ${NEW.size} $same" to false,
            "GREETING ${NEW.size} 1a2b3c4d" to true,
            "GREETING ${NEW.size}" to false,
            "GREETING ${OLD.size}" to true,
            "GREETING 0" to true,
        )) {
            recorder.heard.clear()
            recorder.replies["GQ"] = has
            assertTrue(has, runBlocking { CaptureDaemon.syncGreeting(context) })
            assertEquals(has, sent, recorder.heard.any { it.key == "GP" })
        }
        val file = Greeting.file(context)
        assertTrue(file.setReadable(false))
        try {
            assertEquals(Greeting.Id(NEW.size.toLong(), null), Greeting.id(context))
            recorder.heard.clear()
            recorder.replies["GQ"] = "GREETING ${NEW.size} 1a2b3c4d"
            assertTrue(runBlocking { CaptureDaemon.syncGreeting(context) })
            assertEquals(listOf("GQ"), recorder.heard.map { it.key })
        } finally {
            file.setReadable(true)
        }
    }

    /** Sent, but not what the recorder then has: not taken, so not said to
     *  be there. */
    @Test fun aGreetingTheRecorderHasOtherwiseIsNotSent() {
        for ((reply, taken) in listOf(
            "GREETING ${NEW.size} ${Greeting.idOf(NEW).sum}" to true,
            "GREETING ${NEW.size}" to true,
            "GREETING ${NEW.size} 1a2b3c4d" to false,
            "GREETING ${OLD.size}" to false,
        )) {
            recorder.replies["GP"] = reply
            assertEquals(reply, taken, runBlocking { CaptureDaemon.uploadGreeting(context, NEW) })
        }
    }

    /** Closed from Recents as it is read: finished all the same, and a reason
     *  it could not be used is said on the next screen. */
    @Test fun aFileReadPastItsScreenIsKeptOrToldOnTheNext() {
        val closed = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        screen(closed).run { useFile(picked); closed.cancel(); close() }
        read.complete(GreetingFile.Read.NotAudio)
        eventually("read") { Greeting.making.value == null }
        val next = screen()
        next.readTakeEnding()
        assertEquals("This phone cannot play that file. Try an MP3 or WAV.", next.state.value.greetingProblem)
    }

    /** And one that can be used is the greeting, its screen gone or not. */
    @Test fun aFileReadPastItsScreenIsTheGreeting() {
        Greeting.save(context, OLD)
        val closed = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        screen(closed).run { useFile(picked); closed.cancel(); close() }
        read.complete(made(Greeting.Take.Usable(NEW, 4.0)))
        eventually("read") { Greeting.making.value == null }
        assertArrayEquals(NEW, Greeting.file(context).readBytes())
        val next = screen()
        next.readTakeEnding()
        assertNull(next.state.value.greetingProblem)
    }

    /** While a file is read nothing else becomes the greeting, here or in
     *  another window: a take, a second file, a delete. */
    @Test fun nothingElseBecomesTheGreetingMeanwhile() {
        Greeting.save(context, OLD)
        val screen = screen()
        val other = screen()
        screen.useFile(picked)
        other.startTake()
        assertFalse(other.state.value.takeListening)
        other.useFile(picked)
        assertEquals("Another greeting was being made. Choose the file again.", other.state.value.greetingProblem)
        assertFalse(other.state.value.readingFile)
        other.deleteGreeting()
        assertTrue(Greeting.present(context))
        read.complete(made(Greeting.Take.Usable(NEW, 4.0)))
        eventually("read") { !screen.state.value.readingFile }
        assertArrayEquals(NEW, Greeting.file(context).readBytes())
    }

    /** Nor does a file while a take has the microphone, in another window:
     *  the picker was up as it began. */
    @Test fun aFilePickedUnderATakeWaitsItsTurn() {
        val take = Any()
        Greeting.hold(take)
        val screen = screen()
        screen.useFile(picked)
        assertEquals("Another greeting was being made. Choose the file again.", screen.state.value.greetingProblem)
        assertNull(Greeting.making.value)
        // Stopped, and still being made a greeting of.
        Greeting.make(take)
        Greeting.letGo(take)
        screen.useFile(picked)
        assertFalse(screen.state.value.readingFile)
        Greeting.made(take)
        screen.useFile(picked)
        assertTrue(screen.state.value.readingFile)
        assertNull(screen.state.value.greetingProblem)
    }

    /** The old greeting, played while the new one is read, ends with it. */
    @Test fun thePreviewOfTheOldGreetingEndsWithIt() {
        Greeting.save(context, ByteArray(Greeting.RATE * 2 * 10))
        val screen = screen()
        screen.togglePreview()
        eventually("playing") { screen.state.value.playing }
        screen.useFile(picked)
        assertTrue("still the old one's", screen.state.value.playing)
        read.complete(made(Greeting.Take.Usable(NEW, 4.0)))
        eventually("stopped") { !screen.state.value.playing }
    }

    /** The beep, said with each call the machine may answer and with each
     *  test: a byte at the end, 1 as before and 0 for none. */
    @Test fun theRecorderIsToldOfTheBeepWithEachCallAndTest() {
        val screen = screen()
        for (on in listOf(true, false)) {
            screen.setBeep(on)
            assertEquals(on, screen.state.value.beep)
            recorder.heard.clear()
            runBlocking {
                assertEquals("GO ARMED", CaptureDaemon.goAhead(context, 20_000, 123L))
                CaptureDaemon.armTest(context, incoming = true, arming = 7L)
            }
            val end: Byte = if (on) 1 else 0
            val go = recorder.heard.single { it.key == "Y" }.payload
            assertEquals(4 + 8 + 1, go.size)
            assertEquals(end, go.last())
            assertEquals(end, recorder.heard.single { it.key == "XA" }.payload.last())
        }
        assertEquals(false, AnsweringMachine.beep(context))
        assertEquals("no setting of it sent", 0, recorder.heard.count { it.key == "N" })
    }

    private companion object {
        val OLD = ByteArray(9_600) { 1 }
        val NEW = ByteArray(19_200) { 2 }
    }
}
