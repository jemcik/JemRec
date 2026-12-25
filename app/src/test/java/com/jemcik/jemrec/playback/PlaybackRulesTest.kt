package com.jemcik.jemrec.playback

import com.jemcik.jemrec.playback.PlaybackRules.Access
import com.jemcik.jemrec.playback.PlaybackRules.Focus
import com.jemcik.jemrec.playback.PlaybackRules.Playing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What background playback decides: what audio focus and a pulled plug do,
 *  who may connect. */
class PlaybackRulesTest {
    @Test fun aBriefInterruptionHoldsPlayingBackAndRegainingTheAudioPlaysOn() {
        val held = PlaybackRules.onFocus(Focus.LOSS_TRANSIENT, Playing(wanted = true))
        assertFalse(held.sounding)
        assertTrue(held.wanted)
        assertTrue(PlaybackRules.onFocus(Focus.GAIN, held).sounding)
    }

    @Test fun askedToDuckSpeechPausesInsteadAndPlaysOnAfter() {
        val held = PlaybackRules.onFocus(Focus.LOSS_TRANSIENT_CAN_DUCK, Playing(wanted = true))
        assertFalse(held.sounding)
        assertTrue(PlaybackRules.onFocus(Focus.GAIN, held).sounding)
    }

    @Test fun anotherAppTakingTheAudioPausesUntilTheUserPlays() {
        val lost = PlaybackRules.onFocus(Focus.LOSS, Playing(wanted = true))
        assertEquals(Playing(wanted = false), lost)
        assertFalse(PlaybackRules.onFocus(Focus.GAIN, lost).sounding)
    }

    @Test fun regainingTheAudioNeverStartsWhatWasPaused() {
        val paused = Playing(wanted = false)
        assertEquals(paused, PlaybackRules.onFocus(Focus.LOSS_TRANSIENT, paused))
        assertFalse(PlaybackRules.onFocus(Focus.GAIN, PlaybackRules.onFocus(Focus.LOSS_TRANSIENT, paused)).sounding)
    }

    @Test fun headphonesOutPauseAndAnInterruptionEndingDoesNotUndoIt() {
        assertEquals(Playing(wanted = false), PlaybackRules.onBecomingNoisy(Playing(wanted = true)))
        val held = PlaybackRules.onFocus(Focus.LOSS_TRANSIENT, Playing(wanted = true))
        val unplugged = PlaybackRules.onBecomingNoisy(held)
        assertFalse(PlaybackRules.onFocus(Focus.GAIN, unplugged).sounding)
    }

    @Test fun jemRecChoosesWhatPlaysTheSystemOnlyPlaysItAndOthersAreTurnedAway() {
        assertEquals(Access.ALL, PlaybackRules.access(ownApp = true, trusted = true))
        assertEquals(Access.ALL, PlaybackRules.access(ownApp = true, trusted = false))
        assertEquals(Access.TRANSPORT, PlaybackRules.access(ownApp = false, trusted = true))
        assertEquals(Access.NONE, PlaybackRules.access(ownApp = false, trusted = false))
    }
}
