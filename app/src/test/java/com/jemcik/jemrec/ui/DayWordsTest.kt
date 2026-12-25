package com.jemcik.jemrec.ui

import com.jemcik.jemrec.text.EnglishText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.util.Calendar
import java.util.Locale

/** What the rows under the day headings say of when. */
class DayWordsTest {
    @get:Rule val english = EnglishText()

    private fun at(day: Int, hour: Int, minute: Int = 0): Long =
        Calendar.getInstance().apply { set(2026, Calendar.OCTOBER, day, hour, minute, 0) }.timeInMillis

    @Test fun rowsUnderADayShowOnlyTheTime() {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.UK)
        try {
            assertEquals("09:05", timeUnder(Day.TODAY, at(21, 9, 5)))
            assertEquals("18:00", timeUnder(Day.YESTERDAY, at(20, 18)))
            // Under Earlier the date is the only place the day is said.
            assertEquals("12 Oct, 11:00", timeUnder(Day.EARLIER, at(12, 11)))
            // In Latin digits and English words in any language, as the app's
            // other times are: the phone's own gave Arabic-Indic digits the
            // looks' fonts lack, or a month in its language among English
            // words ("12 Okt" in German, until 0.30).
            for (language in listOf("de", "uk", "ar", "fa")) {
                Locale.setDefault(Locale.forLanguageTag(language))
                assertEquals(language, "12 Oct, 11:00", timeUnder(Day.EARLIER, at(12, 11)))
                assertEquals(language, "09:05", timeUnder(Day.TODAY, at(21, 9, 5)))
            }
        } finally {
            Locale.setDefault(before)
        }
    }
}
