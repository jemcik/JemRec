package com.jemcik.jemrec.recorder

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BackgroundKill.ownStartWasStopped on the start records the Honor itself
 * printed (`dumpsys activity start-info com.jemcik.jemrec`, MagicOS 11,
 * 2026-10-25), parsed into the same Start values the app builds from
 * ApplicationStartInfo. Each moment is the record list as it stood then:
 * the records newer than it dropped. The times are the records' own launch
 * stamps (elapsed time), set against the wake BackgroundKillTest dates at
 * 19:24.
 *
 * What these records showed, and the tests hold: the Honor leaves the pid at
 * 0 in its cold starts - the launcher's included - so a pid alone never picks
 * this process's own; and it marks WARM activity starts wasForceStopped too,
 * after the process's own state, so only process starts may decide.
 */
class BackgroundKillHonorRecordsTest {

    /** When the process began whose start is the newest process start in
     *  [file] from [index] on, in uptime: that record's bind stamp
     *  (START_TIMESTAMP_BIND_APPLICATION, key 3, when the process takes its
     *  own start times), or its launch and 0.1 s, the Honor's launch to bind. */
    private fun startedNs(file: String, index: Int = 0): Long {
        val text = checkNotNull(javaClass.getResource("/honor/$file")).readText()
        val record = text.split("ApplicationStartInfo #").drop(1).drop(index)
            .first { !Regex("""startType=(WARM|HOT)""").containsMatchIn(it) }
        fun stamp(key: Int) = Regex("""timestamps:.*?\b$key=(\d+)""").find(record)?.groupValues?.get(1)?.toLong()
        return stamp(3) ?: (checkNotNull(stamp(0)) + 100_000_000L)
    }

    /** As the app asks: the same start, and 4,428 s later in elapsed time -
     *  what this phone had slept beyond its stamps (8,506 s of launch stamps
     *  against 12,934 s of creation times, first record to last). */
    private fun stopped(starts: List<BackgroundKill.Start>, myPid: Int, startedNs: Long) =
        BackgroundKill.ownStartWasStopped(starts, myPid, startedNs, startedNs + 4_428_000_000_000L)

    private fun starts(file: String): List<BackgroundKill.Start> {
        val text = checkNotNull(javaClass.getResource("/honor/$file")) { "$file is not on the test classpath" }.readText()
        return text.split("ApplicationStartInfo #").drop(1).map { record ->
            fun field(name: String) =
                checkNotNull(Regex("""\b$name=(\w+)""").find(record)) { "a record in $file has no $name=" }.groupValues[1]
            BackgroundKill.Start(
                pid = field("pid").toInt(),
                processStart = field("startType") !in setOf("WARM", "HOT"),
                wasStopped = field("wasForceStopped") == "true",
                launchedNs = Regex("""timestamps:.*?\b0=(\d+)""").find(record)?.groupValues?.get(1)?.toLong(),
            )
        }
    }

    /** As the records stood when the start at [index] (newest first) was the newest. */
    private fun asAt(file: String, index: Int) = starts(file).drop(index)

    @Test fun theRecordersWakeOfAStoppedJemRecIsReadAsStopped() {
        // 19:30: force-stopped, then started by the recorder's exact wake -
        // SERVICE, COLD, pid 0, wasForceStopped=true.
        assertTrue(stopped(starts("start-info-after-wake.txt"), myPid = 4242, startedNs = startedNs("start-info-after-wake.txt")))
    }

    @Test fun theStartJustBeforeItWasNot() {
        // A service's cold start 0.2 s earlier was not stopped.
        assertFalse(stopped(asAt("start-info-after-wake.txt", 1), myPid = 4242, startedNs = startedNs("start-info-after-wake.txt", 1)))
    }

    @Test fun theFirstOpenAfterThe1352KillIsReadAsStopped() {
        // 15:29: the launcher's COLD start, pid 0, wasForceStopped=true - the
        // first start after the 13:52 kill, the open that could tell of it.
        assertTrue(stopped(asAt("start-info-after-launch.txt", 12), myPid = 4242, startedNs = startedNs("start-info-after-launch.txt", 12)))
    }

    @Test fun aStoppedWarmStartWithThisPidDoesNotDecide() {
        // Newest process start: an activity's COLD start, not stopped. Older
        // WARM starts of process 30914 - the pid this test gives itself - say
        // stopped, after their process's state: a start is this process's by
        // being the newest process start, not by carrying its pid. (A newer
        // warm start never deciding is thisProcessesOwnColdStartDecides.)
        assertFalse(stopped(asAt("start-info-after-wake.txt", 4), myPid = 30914, startedNs = startedNs("start-info-after-wake.txt", 4)))
    }

    @Test fun aProcessStartedByAServiceAndThenOpenedWasNotStopped() {
        // 18:21: the newest record is an open in a running process (WARM);
        // the process itself was started by a service, unstopped.
        assertFalse(stopped(starts("start-info-after-launch.txt"), myPid = 24455, startedNs = startedNs("start-info-after-launch.txt")))
    }
}
