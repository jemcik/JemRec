package com.jemcik.jemrec.capture

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession.ConnectionResult
import com.jemcik.jemrec.playback.SessionPlayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * What the session gives a controller it accepts (PlaybackService.accepted):
 * what the deprecated AcceptedResultBuilder(session) gave - the session's
 * default commands - with the player's narrowed for the system's controls.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class PlaybackAcceptedTest {

    @Test fun jemRecItselfGetsTheDefaults() {
        val result = PlaybackService.accepted()
        assertTrue(result.isAccepted)
        assertEquals(ConnectionResult.DEFAULT_SESSION_COMMANDS, result.availableSessionCommands)
        assertEquals(ConnectionResult.DEFAULT_PLAYER_COMMANDS, result.availablePlayerCommands)
    }

    @Test fun theSystemsControlsGetTheTransport() {
        val result = PlaybackService.accepted(SessionPlayer.TRANSPORT)
        assertTrue(result.isAccepted)
        assertEquals(ConnectionResult.DEFAULT_SESSION_COMMANDS, result.availableSessionCommands)
        assertEquals(SessionPlayer.TRANSPORT, result.availablePlayerCommands)
    }
}
