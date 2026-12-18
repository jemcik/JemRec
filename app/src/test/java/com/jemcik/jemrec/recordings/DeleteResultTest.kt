package com.jemcik.jemrec.recordings

import android.app.PendingIntent
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.io.IOException

/**
 * A result's word in the log is its own, not its class's name: the shrunk
 * build logged "DeleteResult$Deleted" where the debug build logged
 * "Deleted" (the 12 and 17 AVDs, 2026-12-17), and the emulator checks read
 * the line. The shrunk build itself is the emulator check's to prove.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class DeleteResultTest {

    @Test fun eachResultSaysItsOwnWord() {
        val app = RuntimeEnvironment.getApplication()
        val request = PendingIntent.getActivity(app, 0, Intent(), PendingIntent.FLAG_IMMUTABLE).intentSender
        assertEquals("Deleted", DeleteResult.Deleted.said)
        assertEquals("NeedsConsent", DeleteResult.NeedsConsent(request).said)
        assertEquals("Failed", DeleteResult.Failed(IOException("a reason with a name in it")).said)
    }
}
