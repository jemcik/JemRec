package com.jemcik.jemrec.text

import android.content.res.Configuration
import android.net.Uri
import com.jemcik.jemrec.R
import com.jemcik.jemrec.calls.CallRules
import com.jemcik.jemrec.playback.PlaybackTitles
import com.jemcik.jemrec.recordings.FileNames
import com.jemcik.jemrec.recordings.Recording
import com.jemcik.jemrec.ui.RecordingsNarrowing
import com.jemcik.jemrec.ui.SettingsFile
import com.jemcik.jemrec.ui.filterRecordings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.text.Bidi
import java.util.Locale

/**
 * What stands where in a line of Hebrew and Latin letters (ReadingOrder.kt),
 * by Unicode's own rules as Java has them. Drawn, it is measured on every
 * screen (DrawnOrder).
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class ReadingOrderTest {
    private val marks = "\u2066\u2067\u2068\u2069\u200F\u200E\u061C"

    /** [text] as it stands on a screen of JemRec's in Hebrew ([rtl]) or in any
     *  other language, from its left edge to its right. */
    private fun seen(text: String, rtl: Boolean): String = seen(text, if (rtl) Bidi.DIRECTION_RIGHT_TO_LEFT else Bidi.DIRECTION_LEFT_TO_RIGHT)

    /** ...and in a notification: by its first letter, and where it has none by
     *  the phone's own language. */
    private fun inNotice(text: String, phoneRtl: Boolean): String =
        seen(text, if (phoneRtl) Bidi.DIRECTION_DEFAULT_RIGHT_TO_LEFT else Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT)

    private fun seen(text: String, direction: Int): String {
        val bidi = Bidi(text, direction)
        val order = text.indices.map { it as Any }.toTypedArray()
        Bidi.reorderVisually(ByteArray(text.length) { bidi.getLevelAt(it).toByte() }, 0, order, 0, text.length)
        return order.map { text[it as Int] }.filter { it !in marks }.joinToString("").replace('\u00A0', ' ')
    }

    private fun hebrew() = RuntimeEnvironment.setQualifiers("+iw-rIL")

    /** JemRec in [jemRec] on a phone in [phone]: Android 13 and later let the
     *  two differ. */
    @Suppress("DEPRECATION") // The app's own resources alone, as Android changes them for its own language.
    private fun languages(phone: String, jemRec: String) {
        val app = RuntimeEnvironment.getApplication()
        RuntimeEnvironment.setQualifiers("+$phone")
        app.resources.updateConfiguration(Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(jemRec)) }, null)
        Words.from(app)
        assertEquals(jemRec, Words.language)
        assertEquals(phone, phone.take(2) in setOf("iw", "ar", "fa", "ur"), Words.phoneRightToLeft())
    }

    @Test fun inHebrewEachPartIsWholeAndTheyFollowFromTheRight() {
        hebrew()
        for ((parts, onScreen) in listOf(
            listOf("Olivia Bennett", "16:02", "4:12") to "4:12 · 16:02 · Olivia Bennett",
            listOf("+44 7700 900461", "0:47") to "0:47 · +44 7700 900461",
            listOf("דנה לוי", "16:02") to "16:02 · יול הנד",
            listOf("Dana דנה", "1.2 MB") to "1.2 MB · הנד Dana",
            listOf("*21#", "(050) 123-4567") to "(050) 123-4567 · *21#",
        )) {
            assertEquals(onScreen, seen(dotted(parts), rtl = true))
            for (phoneRtl in listOf(true, false)) assertEquals(onScreen, inNotice(dotted(parts), phoneRtl))
        }
    }

    /** A row's name, with no text of JemRec's round it. */
    @Test fun aValueByItself() {
        hebrew()
        for (value in listOf("+44 7700 900461", "1.2 MB", "1:47 / 4:12", "20261021_160200_in.ogg", "Dr. Lena Vogel (Work)", "WhatsApp")) {
            assertEquals(value, seen(whole(value), rtl = true))
        }
        assertEquals("Recordings/הנד/20261021.ogg", seen(leftToRight("Recordings/דנה/20261021.ogg"), rtl = true))
        assertEquals("דנה", whole("דנה"))
        assertEquals("90", whole("90"))
        assertEquals("", whole(""))
        assertEquals("", leftToRight(""))
    }

    /** "JemRec" at the start of a sentence stands at the right, its full stop
     *  at the left end, in a notification too. */
    @Test fun aSentenceThatBeginsWithALatinWord() {
        hebrew()
        for (phoneRtl in listOf(true, false)) assertEquals(".הנד JemRec", inNotice(ordered("JemRec דנה."), phoneRtl))
        assertEquals("דנה.", ordered("דנה."))
        assertEquals("JemRec.", ordered("JemRec."))
        assertEquals("דנה JemRec 13", ordered("דנה JemRec 13"))
        // What is put into it does not count, nor in English.
        assertEquals("\u2067Dana דנה\u2069 JemRec 12 MB", ordered("\u2067Dana דנה\u2069 JemRec 12 MB"))
        val title = words(R.string.phone_down_title)
        assertTrue(title, inNotice(title, phoneRtl = false).endsWith("JemRec"))
    }

    @Test fun aNumberStaysBeforeItsUnit() {
        hebrew()
        assertEquals("הנד 12 MB הנד", seen(ordered("דנה 12 MB דנה"), rtl = true))
        assertEquals("הנד 1.5 MB ,32 kbps", seen(ordered("32 kbps, 1.5 MB דנה"), rtl = true))
        assertEquals("העשל 12 MB ךרעב", seen(words(R.string.settings_quality_summary, "", 12), rtl = true).substringBefore(" ,").trim())
        // But for one that is a name's own: the name is whole already.
        assertEquals("דנה \u2067דנה 12 Bob\u2069 \u206612 MB\u2069", ordered("דנה \u2067דנה 12 Bob\u2069 12 MB"))
    }

    /** Two sentences, the first with a Latin word at its end and the second
     *  with a number at its start: "2 Wi-Fi." otherwise. */
    @Test fun sentencesKeepTheirOrder() {
        hebrew()
        assertEquals(".תוקד 2 .Wi-Fi הנד", seen(sentences("דנה Wi-Fi.", "2 דקות."), rtl = true))
    }

    /**
     * A notification of JemRec's in Hebrew on a phone in English: everything
     * in it is in an isolate, so it has no letter to go by, and the phone laid
     * it out from the left - the second sentence first, and of two calls not
     * recorded one from each side (1.28's review).
     */
    @Test fun aNoticeInHebrewOnAPhoneInEnglish() {
        languages(phone = "en-rGB", jemRec = "he")
        val two = sentences("דנה Wi-Fi.", "2 דקות.")
        assertEquals(seen(two, rtl = true), inNotice(two, phoneRtl = false))
        for (name in listOf("+44 7700 900461", "Dana", "דנה", "Dana דנה")) {
            val call = clauses(name, "16:02", "3:12")
            assertEquals("3:12 ,16:02 ,", inNotice(call, phoneRtl = false).take(13))
            assertEquals(seen(call, rtl = true), inNotice(call, phoneRtl = false))
        }
        assertEquals("nothing but a space", " ", gap())
        assertEquals("a value", "16:02", ordered("16:02"))
    }

    /** ...and in English on a phone in Arabic or Hebrew: a caller's number
     *  alone was "900461 7700 44+" there, long before 1.28. */
    @Test fun aNoticeInEnglishOnAPhoneReadFromTheRight() {
        for (phone in listOf("ar-rEG", "iw-rIL", "fa-rIR")) {
            languages(phone, jemRec = "en")
            assertEquals("+44 7700 900461", inNotice(titled("+44 7700 900461"), phoneRtl = true))
            assertEquals("+44 7700 900461, 16:02, 3:12", inNotice(clauses("+44 7700 900461", "16:02", "3:12"), phoneRtl = true))
            assertEquals("יול הנד, 16:02", inNotice(clauses("דנה לוי", "16:02"), phoneRtl = true))
            assertEquals("a report has no marks", "16:02, 3:12", Words.inEnglish { clauses("16:02", "3:12") })
        }
        languages("en-rGB", jemRec = "en")
        assertEquals("+44 7700 900461, 16:02", clauses("+44 7700 900461", "16:02"))
    }

    /** A name that is a title goes by its own letters, with no mark for a
     *  watch to draw as a square; a number needs one. */
    @Test fun aTitleOfItsOwn() {
        for (name in listOf("Dana Levi", "דנה לוי", "Dana דנה", "أحمد", "Dana 2", "")) {
            languages("iw-rIL", jemRec = "he")
            assertEquals(name, titled(name))
            languages("en-rGB", jemRec = "en")
            assertEquals(name, titled(name))
        }
        assertEquals("+44 7700 900461", titled("+44 7700 900461"))
        for (phone in listOf("iw-rIL", "en-rGB")) {
            languages(phone, jemRec = "he")
            for (number in listOf("+44 7700 900461", "*21#", "(050) 123-4567")) {
                for (phoneRtl in listOf(true, false)) assertEquals(number, inNotice(titled(number), phoneRtl))
            }
        }
    }

    /** What a contact's name or number brought along: a mark from a paste, an
     *  isolate without its other end. */
    @Test fun marksThatCameWithAName() {
        val number = "+972 50-123-4567"
        for (rtl in listOf(false, true)) {
            if (rtl) hebrew()
            for (pasted in listOf("\u200F$number", "$number\u200F", "\u202B$number\u202C", "\u202D$number\u202C", "\u200E$number", "\u061C$number", "$number\u061C")) {
                val row = dotted(listOf(pasted, "16:02"))
                assertEquals(if (rtl) "16:02 · $number" else "$number · 16:02", seen(row, rtl))
                assertEquals(number, inNotice(titled(pasted), phoneRtl = rtl))
            }
            for (broken in listOf("\u2068דנה", "דנה\u2069", "\u2069דנה\u2067")) {
                assertEquals(if (rtl) "16:02 · הנד" else "הנד · 16:02", seen(dotted(listOf(broken, "16:02")), rtl))
            }
        }
        // In English, for a phone in English and one in Arabic: a name that
        // kept its mark, in a row and at the start of a notification's text.
        for (phoneRtl in listOf(false, true)) {
            languages(if (phoneRtl) "ar-rEG" else "en-rGB", jemRec = "en")
            for (name in listOf("Dana\u200F", "\u200FDana", "Dana\u061C")) {
                assertEquals("Dana · 16:02 · 4:12", seen(dotted(listOf(name, "16:02", "4:12")), rtl = false))
                assertEquals("Dana, 16:02", inNotice(clauses(name, "16:02"), phoneRtl))
            }
        }
        hebrew()
        val own = whole(clauses("דנה", "16:02"))
        assertEquals("JemRec's own marks stay", own, whole(own))
    }

    /** A letter and a sign of two Chars: neither is a Latin one. */
    @Test fun charactersOfTwoChars() {
        hebrew()
        assertEquals("דנה 😀", whole("דנה 😀"))
        assertEquals("\uD83A\uDD00", whole("\uD83A\uDD00")) // Adlam, read from the right.
    }

    /** A folder and a file inside a sentence, as by themselves. */
    @Test fun aPathInASentence() {
        for (rtl in listOf(false, true)) {
            if (rtl) hebrew()
            val lost = seen(words(R.string.home_folder_lost_named, leftToRight("הקלטות/2026")), rtl)
            assertTrue(lost, "תוטלקה/2026" in lost)
            val file = seen(words(R.string.trash_could_not_restore, leftToRight("דנה@+972501234567_20261227160203.ogg"), "x"), rtl)
            assertTrue(file, "הנד@+972501234567_20261227160203.ogg" in file)
        }
    }

    @Test fun inEnglishOnlyAHebrewOrArabicNameHasMarks() {
        for (value in listOf("Olivia Bennett", "+44 7700 900461", "16:02", "Żółć 5", "山田", "दाना")) assertEquals(value, whole(value))
        assertEquals("a/Dana.ogg", leftToRight("a/Dana.ogg"))
        assertEquals("a/הנד/2026", seen(leftToRight("a/דנה/2026"), rtl = false))
        assertEquals("יול הנד · 16:02 · 4:12", seen(dotted(listOf("דנה לוי", "16:02", "4:12")), rtl = false))
        assertEquals("دمحأ · 16:02", seen(dotted(listOf("أحمد", "16:02")), rtl = false))
        val title = words(R.string.calls_message_title_from, "דנה")
        assertEquals("Message from הנד", inNotice(title, phoneRtl = false))
        assertEquals("no mark for the English text round it", 2, title.count { it in marks })
    }

    /** Every text of JemRec's that begins with a Latin word, filled as the app
     *  fills it, is read from the right by whoever goes by its first letter. */
    @Test fun everyHebrewTextReadsFromTheRight() {
        hebrew()
        val res = RuntimeEnvironment.getApplication().resources
        val ids = R.string::class.java.fields.filter { it.name in TextFiles.english.texts && it.name !in TextFiles.english.fixed && "date_" !in it.name }
        // Hebrew, or nothing but what is put in: not a name alone, "JemRec".
        fun wrong(text: String, places: Int) =
            (outside(text).any { it in 'א'..'ת' } || outside(text).none(Char::isLetterOrDigit) && places > 0) && Bidi(text, Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT).baseIsLeftToRight()
        val wrong = ids.mapNotNull { field ->
            val id = field.getInt(null)
            val places = Regex("%\\d").findAll(res.getString(id)).toSet().size
            val text = words(id, *Array(places) { "Olivia 16:02" })
            field.name.takeIf { wrong(text, places) }
        } + R.plurals::class.java.fields.filter { it.name in TextFiles.english.counts }.flatMap { field ->
            listOf(1, 2, 21).filter { n -> wrong(counted(field.getInt(null), n, *Array(6) { "Olivia 16:02" }), 1) }.map { n -> "${field.name} $n" }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    /** [text] without what its isolates hold, which the first letter is not looked for in. */
    private fun outside(text: String): String {
        var inside = 0
        return text.filter { c ->
            when (c) {
                in '\u2066'..'\u2068' -> { inside++; false }
                '\u2069' -> { inside--; false }
                else -> inside == 0
            }
        }
    }

    /** The player's two lines in the shade and on the lock screen. */
    @Test fun thePlayersTitles() {
        for (phone in listOf("iw-rIL", "en-rGB")) {
            languages(phone, jemRec = "he")
            val phoneRtl = phone == "iw-rIL"
            val at = words(R.string.date_day_and_time, "23\u00A0בדצמ׳", "16:02")
            val of = PlaybackTitles.of("+44 7700 900461", app = "WhatsApp", phoneCall = false, message = false, whenLabel = at)
            assertEquals("+44 7700 900461", inNotice(of.title, phoneRtl))
            assertEquals("16:02 ,׳מצדב 23 · WhatsApp תחיש", inNotice(checkNotNull(of.subtitle), phoneRtl))
            assertEquals("Dana", PlaybackTitles.of("Dana", app = null, phoneCall = true, message = false, whenLabel = "16:02").title)
            // A file that is no call: its time alone.
            assertEquals("16:02 ,׳מצדב 23", inNotice(PlaybackTitles.of(null, app = null, phoneCall = false, message = false, whenLabel = at).title, phoneRtl))
        }
    }

    /** Looked for as it is typed: a day and its time have marks between them. */
    @Test fun aSearchFindsWhatIsShown() {
        hebrew()
        val at = Dates.dayAndTime(1_798_041_720_000L)
        assertTrue(at, at.any { it in marks })
        val recording = Recording(name = "20261223_160200_in.ogg", uri = Uri.EMPTY, whenLabel = at, incoming = true, durationLabel = "4:12", sizeLabel = "1.2 MB")
        val typed = at.withoutMarks().replace('\u00A0', ' ')
        assertEquals(listOf(recording), filterRecordings(listOf(recording), RecordingsNarrowing(query = typed)))
        assertEquals("pasted, marks and all", listOf(recording), filterRecordings(listOf(recording), RecordingsNarrowing(query = " \u202A$at\u202C")))
        assertEquals("Olivia", "Olivia".withoutMarks())
    }

    /** What leaves the screen has none of them. */
    @Test fun noMarksInAFile() {
        hebrew()
        val app = RuntimeEnvironment.getApplication()
        CallRules.setContacts(app, CallRules.Contacts.ONLY)
        val settings = SettingsFile.write(app, "1.28", listOf(listOf("דנה +44 7700 900461", "+44 7700 900461")))
        assertTrue(settings, "דנה" in settings && settings.none { it in marks })
        for (format in FileNames.Format.entries) {
            val name = FileNames.build(format, 1_798_041_720_000L, true, FileNames.Party("+44 7700 900461", "דנה Levi"))
            assertTrue(name, name.none { it in marks })
        }
    }
}
