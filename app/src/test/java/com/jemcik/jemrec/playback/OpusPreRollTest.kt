package com.jemcik.jemrec.playback

import org.junit.Assert.assertEquals
import org.junit.Test

/** Where a seek sends the player: its pre-roll early once its decoder has
 *  decoded, so the decoder's own drop ends before the target (RFC 7845 4.6);
 *  a little early on a fresh decoder where it cannot be. */
class OpusPreRollTest {

    /** 80 ms for the decoder's own drop, and [OpusPreRoll.PAST_MS] for where
     *  that drop ends past the target. */
    @Test fun theDecoderDecodedItIsSentItsPreRollEarly() {
        assertEquals(OpusPreRoll.Seek(4_910L, preRolled = true), OpusPreRoll.seek(5_000, decoded = true))
        assertEquals(OpusPreRoll.Seek(0L, preRolled = true), OpusPreRoll.seek(90, decoded = true))
        assertEquals(80L, OpusPreRoll.MS)
    }

    /** A fresh decoder drops only the pre-skip, and lands past where it is
     *  sent: sent [OpusPreRoll.FRESH_MS] early. */
    @Test fun beforeTheDecoderHasDecodedItIsSentFresh() {
        assertEquals(OpusPreRoll.Seek(5_000L - OpusPreRoll.FRESH_MS, preRolled = false), OpusPreRoll.seek(5_000, decoded = false))
    }

    /** Nothing before the start to pre-roll from: a fresh decoder, from the
     *  start at the nearest. */
    @Test fun nearTheStartItIsSentFresh() {
        assertEquals(OpusPreRoll.Seek(89L - OpusPreRoll.FRESH_MS, preRolled = false), OpusPreRoll.seek(89, decoded = true))
        assertEquals(OpusPreRoll.Seek(0L, preRolled = false), OpusPreRoll.seek(0, decoded = true))
        assertEquals(0L, OpusPreRoll.fresh(OpusPreRoll.FRESH_MS - 1))
    }
}
