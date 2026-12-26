package com.jemcik.jemrec.text

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.util.Locale
import java.util.TimeZone

/** Times and dates in the language JemRec's text is in, whatever the phone's
 *  other settings. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class DatesTest {
    private val zone = TimeZone.getDefault()
    private val locale = Locale.getDefault()

    /** 23 December 2026, 16:02 UTC. */
    private val at = 1_798_041_720_000L

    @Before fun utc() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

    @After fun restore() {
        TimeZone.setDefault(zone)
        Locale.setDefault(locale)
    }

    @Test fun eachLanguageHasItsOwn() {
        RuntimeEnvironment.setQualifiers("+en-rUS")
        assertEquals("16:02", Dates.time(at))
        assertEquals("23 Dec", Dates.day(at))
        assertEquals("23 Dec, 16:02", Dates.dayAndTime(at))
        // The same thread, whose formats are kept.
        RuntimeEnvironment.setQualifiers("+uk-rUA")
        assertEquals("16:02", Dates.time(at))
        assertEquals("23\u00A0груд.", Dates.day(at))
        assertEquals("23\u00A0груд., 16:02", Dates.dayAndTime(at))
    }

    /** A phone in a language JemRec does not have: English, its digits too. */
    @Test fun aLanguageJemRecDoesNotHaveLeavesThemEnglish() {
        RuntimeEnvironment.setQualifiers("+ar-rEG")
        Locale.setDefault(Locale.forLanguageTag("ar-EG-u-nu-arab"))
        assertEquals("23 Dec, 16:02", Dates.dayAndTime(at))
    }

    @Test fun aNewTimeZoneIsTaken() {
        assertEquals("16:02", Dates.time(at))
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Kyiv"))
        assertEquals("18:02", Dates.time(at))
    }
}
