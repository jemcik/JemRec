package com.jemcik.jemrec.capture

import android.media.AudioManager
import com.jemcik.jemrec.contract.Repo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How the app reads a daemon's answer to quit, and what it takes for a call
 *  to be in progress when a BUSY is weighed (DaemonLauncher.retire). */
class QuitTest {

    @Test fun byeAndBusyAreReadAsTheDaemonWritesThem() {
        assertEquals(CaptureDaemon.QuitReply.BYE, CaptureDaemon.parseQuitReply("BYE"))
        assertEquals(CaptureDaemon.QuitReply.BUSY, CaptureDaemon.parseQuitReply("BUSY"))
    }

    @Test fun anythingElseIsNoAnswer() {
        assertEquals(CaptureDaemon.QuitReply.NONE, CaptureDaemon.parseQuitReply(null))
        assertEquals(CaptureDaemon.QuitReply.NONE, CaptureDaemon.parseQuitReply(""))
        assertEquals(CaptureDaemon.QuitReply.NONE, CaptureDaemon.parseQuitReply("BU"))
        assertEquals(CaptureDaemon.QuitReply.NONE, CaptureDaemon.parseQuitReply("NOPE"))
    }

    @Test fun onlyTheNormalAudioModeMeansNoCall() {
        assertFalse(CaptureDaemon.inCall(AudioManager.MODE_NORMAL))
        listOf(
            AudioManager.MODE_RINGTONE,
            AudioManager.MODE_IN_CALL,
            AudioManager.MODE_IN_COMMUNICATION,
            AudioManager.MODE_CALL_SCREENING,
            AudioManager.MODE_CALL_REDIRECT,
            AudioManager.MODE_COMMUNICATION_REDIRECT,
        ).forEach { mode -> assertTrue("mode $mode", CaptureDaemon.inCall(mode)) }
    }

    /** What waits out a call takes only a call's own modes - a ringtone's
     *  or screening's, which an app can leave set, held all of it for ever
     *  (review round 12). */
    @Test fun aCallIsUpOnlyInACallsMode() {
        assertTrue(com.jemcik.jemrec.recorder.DaemonLauncher.callUp(AudioManager.MODE_IN_CALL))
        assertTrue(com.jemcik.jemrec.recorder.DaemonLauncher.callUp(AudioManager.MODE_IN_COMMUNICATION))
        listOf(AudioManager.MODE_NORMAL, AudioManager.MODE_RINGTONE, AudioManager.MODE_CALL_SCREENING)
            .forEach { mode -> assertFalse("mode $mode", com.jemcik.jemrec.recorder.DaemonLauncher.callUp(mode)) }
    }

    /** The reset's stop is said to have run only by its own last word: with
     *  no ADB session it does nothing and answers "<failed: ...>", a text,
     *  so a warning that waited for a throw was never said (review r7c). */
    @Test fun aStopIsSaidToHaveRunOnlyByItsOwnWord() {
        val launcher = com.jemcik.jemrec.recorder.DaemonLauncher
        assertTrue(launcher.stopped("stopped\n"))
        assertTrue(launcher.stopped("pkill: something\nstopped"))
        assertFalse(launcher.stopped("<failed: ADB is not connected>"))
        assertFalse(launcher.stopped(""))
        assertFalse(launcher.stopped("<failed: stopped by a timeout>"))
    }

    /** The reset warns only of a busy recorder its stop did not reach: one
     *  that did not answer is most often none at all (review r7d). */
    @Test fun theResetWarnsOnlyOfABusyRecorderItCouldNotStop() {
        val reset = com.jemcik.jemrec.recorder.RecorderLifecycle
        val busy = com.jemcik.jemrec.recorder.DaemonClient.QuitReply.BUSY
        val none = com.jemcik.jemrec.recorder.DaemonClient.QuitReply.NONE
        val bye = com.jemcik.jemrec.recorder.DaemonClient.QuitReply.BYE
        assertTrue(reset.resetStopNote(busy, "<failed: ADB is not connected>").orEmpty().contains("carries on"))
        assertEquals(null, reset.resetStopNote(busy, "stopped"))
        assertEquals(null, reset.resetStopNote(none, "<failed: ADB is not connected>"))
        assertEquals(null, reset.resetStopNote(bye, ""))
    }

    /** A recorder settling a message handed over says BUSY with the audio
     *  mode normal until it has hung the message's call up: the app waits
     *  longer than that before it calls the recorder wedged and stops it,
     *  which would leave the call up and the microphone muted (the review of
     *  the emulator checks' fix, 2026-12-08). Read from the recorder's code,
     *  so a change to its wait or its tries is weighed here. */
    @Test fun aRecorderSettlingAMessageIsNotCalledWedged() {
        fun recorder(name: String): Long = checkNotNull(
            Regex("""static final (?:long|int) $name = ([0-9_]+)L?;""").find(Repo.recorder),
        ) { "$name is gone from the recorder" }.groupValues[1].replace("_", "").toLong()
        val settles = recorder("CUT_WAIT_MS") + recorder("CUT_HANG_UP_TRIES") * recorder("CUT_HANG_UP_EVERY_MS")
        val wedged = com.jemcik.jemrec.recorder.DaemonLauncher.WEDGE_RECHECKS *
            com.jemcik.jemrec.recorder.DaemonLauncher.WEDGE_RECHECK_MS
        // Not counted in [settles]: the recorder's start before its cap is
        // posted (it answers a quit from its port's opening), Telecom's
        // twenty answers to the hang-up, each a binder call on its looper,
        // and the last read of Telecom's list (about 0.1 s on the 12 and 16
        // AVDs; the ones before it are inside the tries' time).
        val unCounted = 5_000L
        assertTrue(
            "called wedged after $wedged ms, a message settles within $settles ms and $unCounted ms more",
            wedged >= settles + unCounted,
        )
    }
}
