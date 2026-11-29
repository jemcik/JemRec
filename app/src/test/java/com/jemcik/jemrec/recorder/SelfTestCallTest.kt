package com.jemcik.jemrec.recorder

import com.jemcik.jemrec.capture.CaptureDaemon
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The self-test's capture refused or cut short by a call is the call's
 *  doing, said as such - never a pass on what got through (1.13.1). */
class SelfTestCallTest {

    private fun watch(inCall: Boolean = false, recordingSince: Long = 0) = CaptureDaemon.Watch(
        since = 1, watching = true, looperOk = true, mode = 1, inCall = inCall, events = 0, lastEvent = 0,
        offHooks = 0, lastOffHook = 0, recordingSince = recordingSince,
    )

    @Test fun aCallUpOrRecordedIsACall() {
        assertTrue(SelfTest.duringACall(watch(inCall = true)))
        assertTrue(SelfTest.duringACall(watch(recordingSince = 1_791_544_738_000L)))
        assertFalse(SelfTest.duringACall(watch()))
        assertFalse(SelfTest.duringACall(null))
    }

    @Test fun aStreamCutShortDuringACallIsTheCalls() {
        for (packets in 0 until SelfTest.PACKETS_WANTED) {
            assertTrue("$packets", SelfTest.cutByACall(packets, watch(inCall = true)))
        }
    }

    @Test fun aWholeStreamIsNeverPutDownToACall() {
        assertFalse(SelfTest.cutByACall(SelfTest.PACKETS_WANTED, watch(inCall = true)))
    }

    /** Short with no call up: the capture's own shortfall, judged as before. */
    @Test fun aShortStreamWithNoCallIsNotTheCalls() {
        assertFalse(SelfTest.cutByACall(2, watch()))
        assertFalse(SelfTest.cutByACall(2, null))
    }
}
