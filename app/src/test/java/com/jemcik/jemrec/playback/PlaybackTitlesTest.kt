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
            PlaybackTitles.of("Olivia Bennett", app = null, phoneCall = true, message = false, whenLabel = "Today 14:05"),
        )
        assertEquals(
            Titles("Marcus Chen", "WhatsApp call · 3 Oct, 09:12"),
            PlaybackTitles.of("Marcus Chen", app = "WhatsApp", phoneCall = false, message = false, whenLabel = "3 Oct, 09:12"),
        )
        assertEquals(
            Titles("Olivia Bennett", "Message · Today 14:05"),
            PlaybackTitles.of("Olivia Bennett", app = null, phoneCall = true, message = true, whenLabel = "Today 14:05"),
        )
    }

    @Test fun withNobodyKnownItIsTheCallAndWhen() {
        assertEquals(Titles("Phone call", "Today 14:05"), PlaybackTitles.of(null, null, true, false, "Today 14:05"))
    }

    /** Nobody named, a messenger call's caller is its app's call. */
    @Test fun aMessengerCallWithNobodyNamedIsSaidOnce() {
        assertEquals(
            Titles("Viber call", "Today 14:05"),
            PlaybackTitles.of("Viber call", app = "Viber", phoneCall = false, message = false, whenLabel = "Today 14:05"),
        )
    }

    /** Another app's file in the chosen folder, and a messenger recording
     *  renamed: nothing says a phone call, so neither do the controls. */
    @Test fun whatIsNoCallOfJemRecsGoesByItsTime() {
        assertEquals(Titles("Today 14:05", null), PlaybackTitles.of(null, app = null, phoneCall = false, message = false, whenLabel = "Today 14:05"))
        assertEquals(
            Titles("Priya Raman", "Today 14:05"),
            PlaybackTitles.of("Priya Raman", app = null, phoneCall = false, message = false, whenLabel = "Today 14:05"),
        )
    }

    @Test fun lockedNothingOfWhoIsShown() {
        val unlocked = Titles("Olivia Bennett", "Phone call · Today 14:05")
        assertEquals(Titles("Call recording", null), PlaybackTitles.shown(unlocked, locked = true))
        assertEquals(unlocked, PlaybackTitles.shown(unlocked, locked = false))
    }
}
