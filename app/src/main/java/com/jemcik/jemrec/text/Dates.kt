package com.jemcik.jemrec.text

import com.jemcik.jemrec.R
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * The times and dates JemRec shows, in the language its text is in: "16:02",
 * "23 Dec", "23 Dec, 16:02". Always of 24 hours; what stands between the hour
 * and the minutes is the language's own ("16.02" in Indonesian).
 *
 * Its own language, not the phone's: until 1.25 they were English always, as
 * the phone's had put a month in another language among English words, and
 * Arabic-Indic digits, which the looks' fonts do not have, into the lists.
 * The digits are Latin in every language JemRec is in.
 *
 * File names, tags, logs and reports have formats of their own, in English.
 */
internal object Dates {
    /** "16:02". */
    fun time(at: Long): String = here().time.format(Date(at))

    /** "23 Dec". */
    fun day(at: Long): String = here().day.format(Date(at))

    /** "23 Dec, 16:02". */
    fun dayAndTime(at: Long): String = words(R.string.date_day_and_time, day(at), time(at))

    /** Whether a time is in the day [now] is in, on the phone's clock. */
    fun isToday(at: Long, now: Long = System.currentTimeMillis()): Boolean {
        fun day(time: Long) = Calendar.getInstance().run {
            timeInMillis = time
            get(Calendar.YEAR) to get(Calendar.DAY_OF_YEAR)
        }
        return day(at) == day(now)
    }

    /** Made once a thread, and again only when the time zone or the language
     *  has changed: rows compose three times a second while a recording
     *  plays, and a SimpleDateFormat is not cheap to build - nor safe to share
     *  across threads. */
    private class Formats(val zone: TimeZone, val language: String, val dayPattern: String, val timePattern: String) {
        private val locale = Locale.forLanguageTag(language)
        val time = SimpleDateFormat(timePattern, locale).apply { timeZone = zone }
        val day = SimpleDateFormat(dayPattern, locale).apply { timeZone = zone }
    }

    private val formats = ThreadLocal<Formats>()

    private fun here(): Formats {
        // getDefault() hands back a fresh copy each time, so compared by id.
        val zone = TimeZone.getDefault()
        val language = Words.language
        // Patterns, whose letters are no words to put in order: "d בMMM".
        val dayPattern = words(R.string.date_day).withoutMarks()
        val timePattern = words(R.string.date_time).withoutMarks()
        return formats.get()?.takeIf {
            it.zone.id == zone.id && it.language == language && it.dayPattern == dayPattern && it.timePattern == timePattern
        } ?: Formats(zone, language, dayPattern, timePattern).also(formats::set)
    }
}
