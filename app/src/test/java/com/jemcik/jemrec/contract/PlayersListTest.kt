package com.jemcik.jemrec.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Android's list of what plays is asked for in one place, which reads a
 * spoilt one again (the recorder's WholeList). Until 1.27 four places read it
 * themselves, and on Android 13 and 14 each could be told that nothing plays
 * during a call.
 */
class PlayersListTest {
    @Test fun theListOfPlayersIsReadInOnePlace() {
        assertEquals(1, Regex("getActivePlaybackConfigurations").findAll(Repo.sources).count())
        assertTrue(Repo.recorder.contains("WholeList.of(audio::getActivePlaybackConfigurations)"))
    }
}
