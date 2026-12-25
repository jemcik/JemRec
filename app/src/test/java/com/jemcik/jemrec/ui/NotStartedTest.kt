package com.jemcik.jemrec.ui

import com.jemcik.jemrec.recorder.RecorderHealth.Problem
import com.jemcik.jemrec.text.EnglishText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** What Start recorder says when its revive could not start the recorder
 *  (couldNotStart): a reason for each cause the revive can leave, and one for
 *  none kept. */
class NotStartedTest {
    @get:Rule val english = EnglishText()

    @Test fun eachCauseHasItsWords() {
        assertEquals(
            mapOf(
                Problem.NEEDS_WIFI to "could not start the recorder: it needs Wi-Fi for a few seconds, or Start without Wi-Fi's port",
                Problem.NETWORK_NOT_ALLOWED to "could not start the recorder: Android has not allowed Wireless debugging on this Wi-Fi",
                Problem.CANNOT_CONNECT to "could not start the recorder: JemRec cannot connect to Wireless debugging - the pairing may be gone",
                Problem.CANNOT_START to "could not start the recorder: it would not start on this network",
                null to "could not start the recorder: JemRec is off, or setup has not finished",
            ),
            (Problem.entries + null).associateWith(::couldNotStart),
        )
    }
}
