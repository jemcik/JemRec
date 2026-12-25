package com.jemcik.jemrec.playback

import com.jemcik.jemrec.playback.PlaybackTitles.Titles
import com.jemcik.jemrec.text.EnglishText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** The names the system's media controls show for a recording. */
class PlaybackTitlesTest {
    @get:Rule val english = EnglishText()

    @Test fun aKnownCallerIsTheTitleAndTheCallTheLineUnder() {
        assertEquals(
            Titles("Olivia Bennett", "Phone call · Today 14:05"),
            PlaybackTitles.of("Olivia Bennett", app = null, message = false, whenLabel = "Today 14:05"),
        )
        assertEquals(
            Titles("Marcus Chen", "WhatsApp call · 3 Oct, 09:12"),
            PlaybackTitles.of("Marcus Chen", app = "WhatsApp", message = false, whenLabel = "3 Oct, 09:12"),
        )
        assertEquals(
            Titles("Olivia Bennett", "Message · Today 14:05"),
            PlaybackTitles.of("Olivia Bennett", app = null, message = true, whenLabel = "Today 14:05"),
        )
    }

    @Test fun withNobodyKnownItIsTheCallAndWhen() {
        assertEquals(Titles("Phone call", "Today 14:05"), PlaybackTitles.of(null, null, false, "Today 14:05"))
    }

    @Test fun lockedNothingOfWhoIsShown() {
        val unlocked = Titles("Olivia Bennett", "Phone call · Today 14:05")
        assertEquals(Titles("Call recording", null), PlaybackTitles.shown(unlocked, locked = true))
        assertEquals(unlocked, PlaybackTitles.shown(unlocked, locked = false))
    }
}
