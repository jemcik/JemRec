package com.jemcik.jemrec.recordings

import android.net.Uri
import com.jemcik.jemrec.ui.PHONE_SOURCE
import com.jemcik.jemrec.ui.RecordingsNarrowing
import com.jemcik.jemrec.ui.filterRecordings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.util.Calendar
import java.util.Date

/**
 * The list's filtering, which is shared by the visible list and select-all -
 * so a wrong answer here is a wrong row AND a wrong bulk delete.
 *
 * Recordings are built with the exact names RecordingStore gives them, so
 * startedAtMillis parses the same way it does in the app. A Uri mock stands in
 * for the one thing the JVM cannot make.
 */
class RecordingFilterTest {

    private val uri: Uri = Mockito.mock(Uri::class.java)
    private val now = System.currentTimeMillis()
    private val day = 24L * 60 * 60 * 1000

    private fun rec(
        at: Long? = now,
        incoming: Boolean = true,
        caller: String? = null,
        number: String? = null,
        favorite: Boolean = false,
        whenLabel: String = "7 Sep, 16:53",
        name: String = if (at == null) "not-one-of-ours.txt" else RecordingStore.nameFor(Date(at), incoming),
    ) = Recording(
        name = name, uri = uri, whenLabel = whenLabel, incoming = incoming,
        durationLabel = "1:02", sizeLabel = "339 KB",
        caller = caller, number = number, callerFavorite = favorite,
    )

    private fun List<Recording>.names() = map { it.name }

    @Test fun allKeepsEverythingInOrder() {
        val list = listOf(rec(now), rec(now - day), rec(null))
        assertEquals(list.names(), filterRecordings(list, RecordingsNarrowing()).names())
    }

    @Test fun favouritesNarrowToStarredContacts() {
        val alice = rec(now, caller = "Alice", favorite = true)
        val list = listOf(alice, rec(now, caller = "Bob"))
        assertEquals(listOf(alice.name), filterRecordings(list, RecordingsNarrowing(favorites = true)).names())
        assertEquals(2, filterRecordings(list, RecordingsNarrowing()).size)
    }

    @Test fun queryMatchesCallerCaseInsensitivelyAndIsTrimmed() {
        val alice = rec(caller = "Alice Smith")
        val list = listOf(alice, rec(caller = "Bob"))
        assertEquals(listOf(alice.name), filterRecordings(list, RecordingsNarrowing(query = "  alice ")).names())
    }

    @Test fun queryMatchesNumberAndWhenLabel() {
        val withNumber = rec(caller = "Alice", number = "+380501234567", whenLabel = "Today 16:53")
        val list = listOf(withNumber, rec(caller = "Bob", whenLabel = "3 Sep, 09:10"))
        assertEquals(listOf(withNumber.name), filterRecordings(list, RecordingsNarrowing(query = "0501")).names())
        assertEquals(listOf(withNumber.name), filterRecordings(list, RecordingsNarrowing(query = "today")).names())
        // Spaced as a number is written, and long enough to be one.
        assertEquals(listOf(withNumber.name), filterRecordings(list, RecordingsNarrowing(query = "380 50")).names())
    }

    /** A number is found as people type it. Until 1.30 each of these but the
     *  first found nothing. */
    @Test fun aNumberIsFoundHoweverItIsTyped() {
        for ((typed, number) in listOf(
            "0501234567" to "+380501234567",
            "050 123 45 67" to "+380501234567",
            "050 123" to "+380501234567",
            "00380 50 123" to "+380501234567",
            "07700 900461" to "+447700900461",
            "7700-900-461" to "+447700900461",
            "(303) 499-7111" to "+13034997111",
            "06 1234 5678" to "+390612345678",
            "+38 (050) 123" to "+380501234567",
            // With its country's code, for a call that has none.
            "+380 50 123 45 67" to "0501234567",
            "00380501234567" to "0501234567",
            "\u2066050 123 45 67\u2069" to "+380501234567",
        )) {
            val theirs = rec(caller = "Alice", number = number, whenLabel = "Yesterday")
            // Named by number, or a messenger's caller nobody saved: the row
            // has it as the caller, and no number beside it.
            val nameless = rec(caller = number, whenLabel = "Yesterday")
            val spaced = rec(caller = number.chunked(3).joinToString(" "), whenLabel = "Yesterday")
            val list = listOf(theirs, nameless, spaced, rec(caller = "Bob", number = "+12025550147", whenLabel = "Yesterday"))
            assertEquals("$typed for $number", listOf(theirs, nameless, spaced).names(), filterRecordings(list, RecordingsNarrowing(query = typed)).names())
        }
    }

    /** A time, a day or a few digits are looked for as they are typed: read as
     *  a number's, 16:02 would find every number with 1602 in it. */
    @Test fun whatIsNoNumberIsNotLookedForAsOne() {
        val number = rec(caller = "Alice", number = "+380501602211", whenLabel = "Yesterday, 09:10")
        val time = rec(caller = "Bob", number = "+12025550147", whenLabel = "Today, 16:02")
        val named = rec(caller = "Room 38 050", whenLabel = "Yesterday, 09:10")
        val list = listOf(number, time, named)
        assertEquals(listOf(time.name), filterRecordings(list, RecordingsNarrowing(query = "16:02")).names())
        assertEquals(emptyList<String>(), filterRecordings(list, RecordingsNarrowing(query = "16 02")).names())
        assertEquals(listOf(named.name), filterRecordings(list, RecordingsNarrowing(query = "room 38 050")).names())
        assertEquals(emptyList<String>(), filterRecordings(list, RecordingsNarrowing(query = "00000")).names())
        // Nor is a short number any that ends in it.
        val short = rec(caller = "477", number = "477", whenLabel = "Yesterday, 09:10")
        assertEquals(emptyList<String>(), filterRecordings(listOf(short), RecordingsNarrowing(query = "0501234477")).names())
    }

    @Test fun nameForAndStartedAtMillisAgree() {
        val at = Calendar.getInstance().apply { clear(); set(2026, Calendar.SEPTEMBER, 7, 16, 53, 31) }.timeInMillis
        val name = RecordingStore.nameFor(Date(at), incoming = true)
        assertEquals("20260907_165331_in.ogg", name)
        assertEquals(at, rec(name = name).startedAtMillis)
        assertEquals("20260907_165331_out.ogg", RecordingStore.nameFor(Date(at), incoming = false))
    }

    @Test fun callerTakesTheHeadlineAndTimeStepsDown() {
        val anonymous = rec(whenLabel = "Today 16:53")
        assertEquals("Today 16:53", anonymous.title)
        assertEquals("1:02 · 339 KB", anonymous.subtitle)
        val known = rec(caller = "Alice", whenLabel = "Today 16:53")
        assertEquals("Alice", known.title)
        assertEquals("Today 16:53 · 1:02", known.subtitle)
    }
}

/** The Kept toggle: its own axis, like favourites. */
class KeptFilterTest {

    private val uri: Uri = Mockito.mock(Uri::class.java)

    private fun rec(name: String, kept: Boolean, favorite: Boolean = false) = Recording(
        name = name, uri = uri, whenLabel = "7 Sep, 16:53", incoming = true,
        durationLabel = "1:02", sizeLabel = "339 KB", callerFavorite = favorite, kept = kept,
    )

    @Test fun keptOnlyShowsOnlyKept() {
        val list = listOf(rec("a", kept = true), rec("b", kept = false))
        assertEquals(listOf("a"), filterRecordings(list, RecordingsNarrowing(kept = true)).map { it.name })
        assertEquals(listOf("a", "b"), filterRecordings(list, RecordingsNarrowing()).map { it.name })
    }

    @Test fun keptAndFavouritesNarrowTogether() {
        val list = listOf(
            rec("both", kept = true, favorite = true),
            rec("kept", kept = true),
            rec("favourite", kept = false, favorite = true),
        )
        assertEquals(listOf("both"), filterRecordings(list, RecordingsNarrowing(favorites = true, kept = true)).map { it.name })
    }

    @Test fun aSourceLeavesOnlyTheCallsThatCameThatWayAndSourcesCombine() {
        // Named as the recorder names them: a messenger's tag after the
        // direction; none for a phone call.
        val whatsapp = rec("20261021_152400_out_whatsapp.ogg", kept = false)
        val telegram = rec("20261021_141000_in_telegram.ogg", kept = false)
        val phone = rec("20261021_101100_in.ogg", kept = false)
        val list = listOf(whatsapp, telegram, phone)
        fun names(vararg sources: String) = filterRecordings(list, RecordingsNarrowing(sources = sources.toSet())).map { it.name }
        assertEquals(listOf(whatsapp.name), names("whatsapp"))
        assertEquals(listOf(phone.name), names(PHONE_SOURCE))
        // Two sources: calls that came either way - a second can only widen.
        assertEquals(listOf(whatsapp.name, telegram.name), names("whatsapp", "telegram"))
        assertEquals(list.map { it.name }, names())
        // A file someone else put in the chosen folder came no way at all.
        val foreign = listOf(rec("music.ogg", kept = false), rec("20261021_160200.ogg", kept = false))
        assertTrue(filterRecordings(foreign, RecordingsNarrowing(sources = setOf(PHONE_SOURCE))).isEmpty())
        // Still narrowed by the other chips: none of these is kept.
        assertEquals(emptyList<String>(), filterRecordings(list, RecordingsNarrowing(kept = true, sources = setOf("whatsapp", "telegram"))))
    }
}
