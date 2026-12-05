package com.jemcik.jemrec.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where the recorder's launch is stamped (DaemonLauncher.ensureRunningLocked):
 * wiring a JVM test cannot run - the launch needs adbd - so this reads it.
 * The wall-clock stamp is written before the launch command, as the call
 * path's cut has it (CallMonitorService.cutSince); the one on the clock since
 * boot once the command has returned, so a freeze that held the command
 * back reads as a start inside the cable watch's gap, and is told
 * (CableWatch.ranThrough; 1.14's fifth review of fixes, A L1).
 */
class LaunchStampTest {

    private val launcher = Repo.code(Repo.text("app/src/main/java/com/jemcik/jemrec/recorder/DaemonLauncher.kt"), kotlin = true)

    /** Where each write of [field] starts: not its declaration, nor a test. */
    private fun writes(field: String) =
        Regex("""(?<!var )\b$field\s*=(?!=)""").findAll(launcher).map { it.range.first }.toList()

    /** The launch's exec: the call whose command starts app_process, from
     *  its name to its own closing parenthesis. */
    private fun launch(): IntRange {
        val command = launcher.indexOf("app_process / \$MAIN_CLASS")
        assertTrue("the launch command", command >= 0)
        val open = launcher.lastIndexOf("exec(", command)
        var depth = 0
        var i = open + "exec".length
        do {
            when (launcher[i]) {
                '(' -> depth++
                ')' -> depth--
            }
            i++
        } while (depth > 0)
        return open until i
    }

    /** Its clock and its place in one: the wall clock, and nothing between
     *  it and the launch - written above the out-of-date recorder's return,
     *  a whole call's file would be marked a part (1.14's sixth review of
     *  fixes, A L1). */
    @Test
    fun theWallClockStampIsWrittenRightBeforeTheLaunch() {
        val at = writes("launchedAtMs")
        assertEquals(1, at.size)
        assertTrue("written before the launch", at.single() < launch().first)
        assertEquals("launchedAtMs = System.currentTimeMillis()", launcher.substring(at.single(), launch().first).trim())
    }

    /** The clock since boot, the first thing after the launch's exec. */
    @Test
    fun theBootClockStampIsWrittenOnceTheLaunchCommandReturned() {
        val at = writes("launchedAtBootMs")
        assertEquals(1, at.size)
        val after = launcher.substring(launch().last + 1).trimStart()
        assertTrue(after.take(60), after.startsWith("launchedAtBootMs = SystemClock.elapsedRealtime()\n"))
    }
}
