package com.jemcik.jemrec.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BackgroundKill.ownStartWasStopped on start records two AVDs printed after a
 * restart (`dumpsys activity start-info com.jemcik.jemrec`, 2026-11-30), as
 * the app reads them: Android keeps the records across a restart, and a
 * launch stamp counts from its own boot.
 *
 * - The Android 17 AVD: this boot's starts first, then two kept from the boot
 *   before, whose stamps are larger - that boot had been up longer. Every
 *   record carries Android 16's creation time (dumpsys prints it; the API does
 *   not give it), and the list runs by it. The newest process start (pid 14481) is the open after a Force stop: COLD,
 *   wasForceStopped=true.
 * - The Android 15 AVD, 41 s after a cold boot: the boots before's records
 *   first, by their larger stamps - the first process start among them a
 *   stopped COLD one with pid 0 - and this boot's last: an open in a running
 *   process (WARM, 36.3 s) and the broadcast's cold start that began it
 *   (21.86 s, not stopped). No creation times.
 */
class BackgroundKillRestartRecordsTest {

    private class Record(val start: BackgroundKill.Start, val boundNs: Long?)

    private fun records(file: String): List<Record> {
        val text = checkNotNull(javaClass.getResource(file)) { "$file is not on the test classpath" }.readText()
        return text.split("ApplicationStartInfo #").drop(1).map { record ->
            fun field(name: String) =
                checkNotNull(Regex("""\b$name=(\w+)""").find(record)) { "a record has no $name=" }.groupValues[1]
            fun stamp(key: Int) = Regex("""timestamps:.*?\b$key=(\d+)""").find(record)?.groupValues?.get(1)?.toLong()
            Record(
                BackgroundKill.Start(
                    pid = field("pid").toInt(),
                    processStart = field("startType") !in setOf("WARM", "HOT"),
                    wasStopped = field("wasForceStopped") == "true",
                    launchedNs = stamp(0),
                ),
                // START_TIMESTAMP_BIND_APPLICATION (key 3): when the process
                // takes its own start times (handleBindApplication).
                boundNs = stamp(3),
            )
        }
    }

    /** As the app asks, this process's start [startedNs] in uptime, and an
     *  hour later in elapsed time: an emulator hardly sleeps, a phone does. */
    private fun stopped(starts: List<BackgroundKill.Start>, myPid: Int, startedNs: Long) =
        BackgroundKill.ownStartWasStopped(starts, myPid, startedNs, startedNs + 3_600_000_000_000L)

    private val avd17 = "/avd17/start-info-after-reboot.txt"
    private val avd15 = "/avd15/start-info-after-reboot.txt"

    @Test fun theOpenAfterAForceStopIsReadAsStoppedAfterARestart() {
        val records = records(avd17)
        val mine = records.first { it.start.pid == 14481 }
        assertTrue(stopped(records.map { it.start }, myPid = 14481, startedNs = mine.boundNs!!))
    }

    @Test fun theLatestLaunchIsABootBeforesStart() {
        // What picking by the latest launch took for this process's start
        // until 1.13.3: one of the boot before's (pids 15504 and 14986, the
        // list's last two), another pid - "not stopped".
        val records = records(avd17)
        val latest = records.filter { it.start.processStart }.maxBy { it.start.launchedNs!! }
        assertEquals(15504, latest.start.pid)
        assertEquals(listOf(15504, 14986), records.takeLast(2).map { it.start.pid })
    }

    @Test fun android15sFirstProcessStartAfterARestartIsABootBefores() {
        // What the list's order, or the latest launch, took for this
        // process's start on 15: a stopped cold start of a boot before - a
        // false warning.
        val starts = records(avd15).map { it.start }
        val first = starts.first { it.processStart }
        assertTrue(first.wasStopped)
        assertEquals(first, starts.filter { it.processStart }.maxBy { it.launchedNs!! })
    }

    @Test fun android15sOwnStartAfterARestartIsThisBoots() {
        // This boot's broadcast cold start launched at 21.86 s; the process
        // started a moment after (its bind time is not in the record yet:
        // 0.1 s taken, as on the Honor). Not stopped: no warning.
        val starts = records(avd15).map { it.start }
        val startedNs = 21_857_207_593L + 100_000_000L
        assertFalse(stopped(starts, myPid = 4321, startedNs = startedNs))
        // Had that start been a stopped one, it would say so.
        val marked = starts.map { if (it.launchedNs == 21_857_207_593L) it.copy(wasStopped = true) else it }
        assertTrue(stopped(marked, myPid = 4321, startedNs = startedNs))
    }
}
