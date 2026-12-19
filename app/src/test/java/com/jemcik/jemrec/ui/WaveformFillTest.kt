package com.jemcik.jemrec.ui

import android.net.Uri
import com.jemcik.jemrec.recordings.PlacesAnswered
import com.jemcik.jemrec.recordings.Recording
import com.jemcik.jemrec.recordings.WaveformCache
import com.jemcik.jemrec.recordings.Waveforms
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The waveform fill-in: the rows on screen that have none, newest first, one
 * at a time, and nothing else - until 1.19.2 it went over the whole library
 * after every reading (issue #211).
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class WaveformFillTest {

    private val app = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ownDecode = Waveforms.decode

    /** Each recording decoded, in order; [during] runs inside each. */
    private val decoded = CopyOnWriteArrayList<String>()
    @Volatile private var during: (String, () -> Boolean) -> List<Float>? = { _, _ -> List(Waveforms.LEVELS) { 0.5f } }

    @Before fun decodeHere() {
        Waveforms.decode = { name, _, _, keepGoing ->
            decoded += name
            during(name, keepGoing)
        }
    }

    @After fun noStandIns() {
        // Waited for: a row still asking would be the next test's.
        runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
        Waveforms.decode = ownDecode
        for (r in listOf(oldest, older, newest)) WaveformCache.writingEnded(app, r.name)
        assertEquals(emptyList<Recording>(), RowsWithoutWaveform.rows.value)
    }

    private fun recording(stamp: String) = Recording(
        name = "${stamp}_in.ogg",
        uri = Uri.parse("jemrec-test://$stamp"),
        whenLabel = "",
        incoming = true,
        durationLabel = "1:00",
        sizeLabel = "1.0 MB",
    )

    private val oldest = recording("20261019_101010")
    private val older = recording("20261020_101010")
    private val newest = recording("20261021_101010")

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000L
        while (!done()) {
            assertTrue("never: $what; decoded $decoded", System.nanoTime() < end)
            Thread.sleep(5)
        }
    }

    private fun asks(recording: Recording) = scope.launch { RowsWithoutWaveform.ask(recording) }
        .also { until("${recording.name} asked") { recording in RowsWithoutWaveform.rows.value } }

    private fun letGo(row: Job) = runBlocking { row.cancelAndJoin() }

    private fun fill(state: UiState = UiState()) = WaveformFill(app, scope, MutableStateFlow(state))

    /** A library of three, one row on screen: that one's alone. */
    @Test fun onlyARowOnScreenIsWorkedOut() {
        val fill = fill(UiState(recordings = listOf(newest, older, oldest), canReadAudio = true))
        scope.launch { fill.whileShown() }
        Thread.sleep(200)
        assertEquals("no row asks", emptyList<String>(), decoded)
        asks(older)
        until("its waveform") { Waveforms.has(app, older.name) }
        Thread.sleep(200)
        assertEquals(listOf(older.name), decoded)
    }

    /** Newest first whatever order they asked in, one at a time, each once. */
    @Test fun theNewestRowIsFirst() {
        listOf(oldest, newest, older).forEach(::asks)
        scope.launch { fill().whileShown() }
        until("all three") { decoded.size == 3 && Waveforms.has(app, oldest.name) }
        assertEquals(listOf(newest.name, older.name, oldest.name), decoded)
    }

    /** A row scrolled away before its turn is passed over, and one that came
     *  while another was being worked out is next. */
    @Test fun aRowGoneIsLetGoAndOneThatCameMeanwhileIsNext() {
        val goOn = CountDownLatch(1)
        during = { name, _ ->
            if (name == newest.name) goOn.await(10, TimeUnit.SECONDS)
            List(Waveforms.LEVELS) { 0.5f }
        }
        asks(newest)
        val away = asks(older)
        scope.launch { fill().whileShown() }
        until("the first under way") { newest.name in decoded }
        letGo(away)
        asks(oldest)
        goOn.countDown()
        until("the one that came") { Waveforms.has(app, oldest.name) }
        assertEquals(listOf(newest.name, oldest.name), decoded)
    }

    /** Stopped with the screen: the decode under way is told, nothing of it
     *  is kept or held against the recording, and shown again it is worked
     *  out. */
    @Test fun stoppedItLeavesWhatItWasAtAndGoesOnFromThere() {
        val told = CountDownLatch(1)
        during = { _, keepGoing ->
            // Capped: never told, it held the whole run.
            val until = System.nanoTime() + 5_000_000_000L
            while (keepGoing() && System.nanoTime() < until) Thread.sleep(5)
            if (!keepGoing()) told.countDown()
            null
        }
        asks(newest)
        val fill = fill()
        val shown = scope.launch { fill.whileShown() }
        until("the decode under way") { decoded.isNotEmpty() }
        runBlocking { shown.cancelAndJoin() }
        assertTrue("the decode was told", told.await(1, TimeUnit.SECONDS))
        assertFalse(Waveforms.has(app, newest.name))
        during = { _, _ -> List(Waveforms.LEVELS) { 0.5f } }
        scope.launch { fill.whileShown() }
        until("its waveform, shown again") { Waveforms.has(app, newest.name) }
    }

    /** One that will not decode is not tried at every turn, and holds up
     *  none of the others. */
    @Test fun oneThatWillNotDecodeIsLeftForNow() {
        during = { name, _ -> if (name == newest.name) null else List(Waveforms.LEVELS) { 0.5f } }
        val row = asks(newest)
        scope.launch { fill().whileShown() }
        until("its try") { decoded.isNotEmpty() }
        asks(older)
        until("the other's") { Waveforms.has(app, older.name) }
        letGo(row)
        asks(newest)
        Thread.sleep(200)
        assertEquals(listOf(newest.name, older.name), decoded)
    }

    /** Levels that cannot be written - the phone full - are drawn from
     *  memory, and hold up no other row: the same one was next again without
     *  end, a core at full speed while the app was up (review round 1). */
    @Test fun oneThatCannotBeKeptIsNotWorkedOutWithoutEnd() {
        val inItsPlace = WaveformCache.cacheFile(app, newest.name).apply { mkdirs() }
        assertTrue(inItsPlace.isDirectory)
        asks(newest)
        asks(older)
        val told = Waveforms.kept.value
        scope.launch { fill().whileShown() }
        until("the older's") { Waveforms.has(app, older.name) }
        Thread.sleep(200)
        assertEquals(listOf(newest.name, older.name), decoded)
        assertFalse(Waveforms.has(app, newest.name))
        assertEquals("in memory, for its row to draw", Waveforms.LEVELS, Waveforms.peek(newest.name)?.size)
        assertTrue("and its row is told", Waveforms.kept.value >= told + 2)
        inItsPlace.delete()
    }

    /** One that failed at one address is tried at another: the same name in
     *  another folder is another file. */
    @Test fun oneThatFailedIsTriedWhereItIsNow() {
        during = { _, _ -> if (decoded.size == 1) null else List(Waveforms.LEVELS) { 0.5f } }
        val row = asks(newest)
        scope.launch { fill().whileShown() }
        until("its try") { decoded.size == 1 }
        letGo(row)
        asks(newest.copy(uri = Uri.parse("jemrec-test://another-folder")))
        until("its waveform") { Waveforms.has(app, newest.name) }
        assertEquals(2, decoded.size)
    }

    /** One whose file began to be written again while it was worked out is
     *  not held against it: it is worked out once the writing is over. */
    @Test fun oneBeingWrittenMeanwhileIsNotHeldAgainstIt() {
        during = { name, _ ->
            if (name == newest.name && decoded.size == 1) {
                Waveforms.writingStarted(name)
                null
            } else {
                List(Waveforms.LEVELS) { 0.5f }
            }
        }
        val row = asks(newest)
        asks(older)
        scope.launch { fill().whileShown() }
        // Past it, and the next one done: what it made of the try is made.
        until("the older's") { Waveforms.has(app, older.name) }
        Waveforms.writingEnded(app, newest.name)
        letGo(row)
        asks(newest)
        until("its waveform") { Waveforms.has(app, newest.name) }
        assertEquals(listOf(newest.name, older.name, newest.name), decoded)
    }

    /** A waveform whose recording is in neither list stays while a place
     *  did not answer - a chosen folder lost had all of its recordings'
     *  worked out again when it came back - and goes once every place
     *  answers (1.19's lows, E1). */
    @Test fun aPlaceThatDidNotAnswerPrunesNoWaveform() {
        val cached = WaveformCache.cacheFile(app, older.name).apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(Waveforms.LEVELS))
            setLastModified(0L)
        }
        fun read(state: UiState) = runBlocking { fill(state).prune().join() }
        read(UiState(canReadAudio = true, placesAnswered = PlacesAnswered(folder = false)))
        assertTrue("kept while a place did not answer", cached.exists())
        read(UiState(canReadAudio = true))
        assertFalse("gone once every place answered", cached.exists())
    }
}
