package com.jemcik.jemrec.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The recorder's start, written in two places: the app's launch line
 * (DaemonLauncher), and the recorder's own for the fresh copy it starts
 * after Android's framework restarts (the recorder's Launch, 1.16.1). Each
 * names the settings it passes in the environment, the class app_process
 * runs, the port and the log: a setting added to the app's line and not the
 * recorder's would leave every recorder after a restart without it, and no
 * test of either side would see it. The recorder's LaunchTest holds each
 * setting's read to undo its write.
 */
class LaunchEnvironmentTest {

    private val launcher = Repo.code(Repo.text("app/src/main/java/com/jemcik/jemrec/recorder/DaemonLauncher.kt"), kotlin = true)
    private val recorder = Repo.recorder

    /** The app's launch line: from the exec holding app_process to its end,
     *  its string pieces joined as Kotlin joins them. */
    private val appLine: String by lazy {
        val at = launcher.indexOf("app_process / \$MAIN_CLASS")
        assertTrue("the launch line", at >= 0)
        launcher.substring(launcher.lastIndexOf("exec(", at), launcher.indexOf("&\"", at) + 2)
            .replace(Regex(""""\s*\+\s*""""), "")
    }

    private fun constant(code: String, name: String): String {
        val found = Regex("""\b$name\s*=\s*"([^"]*)"""").findAll(code).map { it.groupValues[1] }.toSet()
        assertEquals("one value of $name", 1, found.size)
        return found.single()
    }

    @Test
    fun theSameSettingsGoInTheEnvironmentOnBothSides() {
        val app = Regex("""\b(JEMREC_\w+)=""").findAll(appLine).map { it.groupValues[1] }.toSet()
        val ours = Regex("""static final String \w+_ENV = "(JEMREC_\w+)";""").findAll(recorder).map { it.groupValues[1] }.toSet()
        assertTrue("no JEMREC_ names in the app's launch line: is the pattern stale?", app.size >= 7)
        assertEquals(app, ours)
        // And each is written for the fresh copy (Launch.environment).
        for (name in Regex("""static final String (\w+_ENV) = "JEMREC_""").findAll(recorder).map { it.groupValues[1] }) {
            assertTrue("$name not written for the fresh recorder", Regex("""env\.put\($name,""").containsMatchIn(recorder))
        }
        // The message a recorder hands to the fresh one: never the app's.
        val cut = constant(recorder, "MESSAGE_CUT")
        assertTrue("the handover's name is no JEMREC_ name", cut.startsWith("JEMREC_"))
        assertTrue("the app's launch line carries $cut", !appLine.contains(cut))
        assertTrue("$cut not written for the fresh recorder", Regex("""env\.put\(MESSAGE_CUT,""").containsMatchIn(recorder))
        // The jar app_process loads, on both.
        assertTrue(appLine.contains("CLASSPATH=\$DEVICE_PATH"))
        assertTrue(recorder.contains("env.put(\"CLASSPATH\""))
    }

    @Test
    fun theSameClassPortAndLog() {
        assertEquals(constant(launcher, "MAIN_CLASS"), constant(recorder, "MAIN_CLASS"))
        assertEquals(constant(launcher, "DEVICE_PATH"), constant(recorder, "JAR_PATH"))
        assertEquals(constant(launcher, "LOG_PATH"), constant(recorder, "LOG_PATH"))
        val appPort = Regex("""const val PORT\s*=\s*(\d+)""").find(Repo.app)?.groupValues?.get(1)
        val ourPort = Regex("""static final int DEFAULT_PORT = (\d+);""").find(recorder)?.groupValues?.get(1)
        assertEquals(appPort, ourPort)
    }

    @Test
    fun bothLinesStartItTheSameWay() {
        // The log before kept, a session of its own, nothing on stdin, the
        // log written, in the background.
        for (piece in listOf("mv -f \$LOG_PATH \$LOG_PATH.1 2>/dev/null; ", "setsid nohup app_process / \$MAIN_CLASS \$PORT",
            "< /dev/null > \$LOG_PATH 2>&1 &")) {
            assertTrue("the app's line lost '$piece'", appLine.contains(piece))
        }
        for (piece in listOf("\"/system/bin/mv -f \" + log + \" \" + log + \".1 2>/dev/null; \"",
            "\"/system/bin/setsid /system/bin/nohup /system/bin/app_process / \" + MAIN_CLASS + \" \" + port",
            "\" < /dev/null > \" + log + \" 2>&1 &\"")) {
            assertTrue("the recorder's line lost $piece", recorder.contains(piece))
        }
    }
}
