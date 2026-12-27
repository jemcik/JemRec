package com.jemcik.jemrec.text

import com.jemcik.jemrec.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/** Things counted as the language of the text counts them, from the app's own
 *  resources: the rule for a test off the phone (EnglishText) counts by
 *  itself and says nothing of what Android does. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [33, 36])
class CountedTest {
    private fun calls() = listOf(0, 1, 2, 5, 21).map { counted(R.plurals.list_calls, it) }

    /** On a phone in a language JemRec is not in the text is English, and is
     *  counted as English: Android's own way gave "1 calls" in Japanese, which
     *  has one form for every number (Korean is the same), "21 call" in Russian
     *  and "0 call" in Armenian, as in French (1.25's review). */
    @Test fun anotherLanguagesPhoneCountsInEnglish() {
        val english = listOf("0 calls", "1 call", "2 calls", "5 calls", "21 calls")
        for (phone in listOf("+en-rUS", "+ko-rKR", "+ru-rRU", "+hy-rAM", "+ar-rEG")) {
            RuntimeEnvironment.setQualifiers(phone)
            assertEquals(phone, english, calls())
        }
    }

    /** One form with no number in it says a lie of 21. */
    @Test fun twentyOneIsNotOne() {
        RuntimeEnvironment.setQualifiers("+ru-rRU")
        assertEquals("21 calls were not recorded", counted(R.plurals.calls_missed_title, 21))
    }

    /** Ukrainian by its own rules, after English and before it. */
    @Test fun ukrainianCountsItsOwnWay() {
        RuntimeEnvironment.setQualifiers("+ko-rKR")
        calls()
        RuntimeEnvironment.setQualifiers("+uk-rUA")
        assertEquals(listOf("0 викликів", "1 виклик", "2 виклики", "5 викликів", "21 виклик"), calls())
        assertEquals("21 calls", Words.inEnglish { counted(R.plurals.list_calls, 21) })
        RuntimeEnvironment.setQualifiers("+ru-rRU")
        assertEquals("21 calls", counted(R.plurals.list_calls, 21))
    }
}
