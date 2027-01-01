package com.jemcik.jemrec.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

/** The Today / Yesterday / Earlier headings over the lists. */
class DaySectionsTest {
    /** 21 Oct 2026, 00:30 local - half an hour into a day, where "the last
     *  24 hours" and "yesterday" disagree. */
    private val now = Calendar.getInstance().apply { set(2026, Calendar.OCTOBER, 21, 0, 30, 0) }.timeInMillis

    private fun at(day: Int, hour: Int, minute: Int = 0): Long =
        Calendar.getInstance().apply { set(2026, Calendar.OCTOBER, day, hour, minute, 0) }.timeInMillis

    @Test fun headingsFollowTheCalendarNotTheClock() {
        assertEquals(Day.TODAY, dayOf(at(21, 0, 5), now))
        // An hour ago, but before midnight: yesterday, not today.
        assertEquals(Day.YESTERDAY, dayOf(at(20, 23, 30), now))
        assertEquals(Day.YESTERDAY, dayOf(at(20, 0, 1), now))
        assertEquals(Day.EARLIER, dayOf(at(19, 23, 59), now))
    }

    @Test fun unknownIsOtherAndTheFutureIsToday() {
        // A name that is not one of ours has no time; the list sorts it last,
        // under a heading of its own - not "Earlier", which its row's file
        // date ("Today 16:02") could contradict.
        assertEquals(Day.OTHER, dayOf(null, now))
        // A clock set back after a call: still today, not dropped under Earlier.
        assertEquals(Day.TODAY, dayOf(at(22, 9), now))
    }

    @Test fun runsKeepTheListsOrder() {
        val times = listOf(at(21, 0, 10), at(20, 18), at(20, 9), at(12, 11), null)
        val runs = byDay(times, now) { it }
        assertEquals(listOf(Day.TODAY, Day.YESTERDAY, Day.EARLIER, Day.OTHER), runs.map { it.first })
        assertEquals(listOf(1, 2, 1, 1), runs.map { it.second.size })
        // Nothing is lost or reordered.
        assertEquals(times, runs.flatMap { it.second })
    }

    /** A heading is the day's, wherever it stands - Today's going with its
     *  last call must not become Yesterday's - and none is used twice, which
     *  the list throws on. */
    @Test fun aHeadingIsKeyedByItsDay() {
        assertEquals(listOf("day-TODAY", "day-YESTERDAY", "day-EARLIER"), dayKeys(listOf(Day.TODAY, Day.YESTERDAY, Day.EARLIER)))
        assertEquals("day-YESTERDAY", dayKeys(listOf(Day.YESTERDAY, Day.EARLIER)).first())
        assertEquals(listOf("day-TODAY", "day-EARLIER", "day-TODAY#2"), dayKeys(listOf(Day.TODAY, Day.EARLIER, Day.TODAY)))
    }

    @Test fun aDayIsKeyedByItsYearAndItsDayOfTheYear() {
        // 21 October 2026 is the 294th day of 2026.
        assertEquals(2026 * 1000 + 294, dayStamp(at(21, 12)))
    }

    @Test fun groupingIsRedoneWhenTheDayTurns() {
        assertEquals(dayStamp(at(21, 0, 1)), dayStamp(at(21, 23, 59)))
        assertEquals(false, dayStamp(at(20, 23, 59)) == dayStamp(at(21, 0, 1)))
    }
}
