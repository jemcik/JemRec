package com.jemcik.jemrec.ui

import com.jemcik.jemrec.R
import com.jemcik.jemrec.text.Dates
import com.jemcik.jemrec.text.words

/*
 * What the day headings (DaySections.kt) say. Apart from the grouping, which
 * uses nothing of Android: words are read from the app's resources.
 */

internal val Day.title: String
    get() = words(
        when (this) {
            Day.TODAY -> R.string.day_today
            Day.YESTERDAY -> R.string.day_yesterday
            Day.EARLIER -> R.string.day_earlier
            Day.OTHER -> R.string.day_other
        },
    )

/** When, as a row under [day] shows it: the time alone where the heading
 *  already says the day, the date as well under the others. */
internal fun timeUnder(day: Day, at: Long): String =
    if (day == Day.TODAY || day == Day.YESTERDAY) Dates.time(at) else Dates.dayAndTime(at)
