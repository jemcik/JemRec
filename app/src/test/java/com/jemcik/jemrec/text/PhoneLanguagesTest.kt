package com.jemcik.jemrec.text

import android.content.res.Configuration
import android.os.LocaleList
import com.jemcik.jemrec.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.util.TimeZone

/** Which of JemRec's languages a phone gets, by its own language and country,
 *  and that the counts and the dates come in that same one. Android picks it:
 *  another country's Spanish or Portuguese is still that language, and Chinese
 *  goes by its script, so Taiwan's is not Simplified. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [33, 36])
class PhoneLanguagesTest {
    private val zone = TimeZone.getDefault()

    /** 23 December 2026, 16:02 UTC. */
    private val at = 1_798_041_720_000L

    @Before fun utc() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

    @After fun restore() = TimeZone.setDefault(zone)

    private fun check(phone: String, language: String, date: String, vararg calls: String) {
        RuntimeEnvironment.setQualifiers(phone)
        assertEquals(phone, language, words(R.string.language))
        assertEquals(phone, date, Dates.dayAndTime(at))
        assertEquals(phone, calls.toList(), listOf(0, 1, 2, 21).map { counted(R.plurals.list_calls, it) })
    }

    @Test fun spanish() {
        for (phone in listOf("+es-rES", "+es-rMX", "+es-rUS", "+b+es+419")) {
            check(phone, "es", "23\u00A0dic, 16:02", "0 llamadas", "1 llamada", "2 llamadas", "21 llamadas")
        }
    }

    /** Portuguese counts nothing as one. */
    @Test fun portuguese() {
        for (phone in listOf("+pt-rBR", "+pt-rPT")) {
            check(phone, "pt-BR", "23\u00A0dez., 16:02", "0 chamada", "1 chamada", "2 chamadas", "21 chamadas")
        }
    }

    @Test fun italian() {
        for (phone in listOf("+it-rIT", "+it-rCH")) {
            check(phone, "it", "23\u00A0dic, 16:02", "0 chiamate", "1 chiamata", "2 chiamate", "21 chiamate")
        }
    }

    @Test fun japanese() = check("+ja-rJP", "ja", "12月23日 16:02", "0 件の通話", "1 件の通話", "2 件の通話", "21 件の通話")

    @Test fun simplifiedChinese() {
        for (phone in listOf("+zh-rCN", "+zh-rSG", "+b+zh+Hans+CN")) {
            check(phone, "zh-CN", "12月23日 16:02", "0 次通话", "1 次通话", "2 次通话", "21 次通话")
        }
    }

    @Test fun turkish() {
        for (phone in listOf("+tr-rTR", "+tr-rCY")) {
            check(phone, "tr", "23\u00A0Ara, 16:02", "0 arama", "1 arama", "2 arama", "21 arama")
        }
    }

    @Test fun german() {
        for (phone in listOf("+de-rDE", "+de-rAT", "+de-rCH")) {
            check(phone, "de", "23.\u00A0Dez., 16:02", "0 Anrufe", "1 Anruf", "2 Anrufe", "21 Anrufe")
        }
    }

    /** French counts nothing as one, as Portuguese does. */
    @Test fun french() {
        for (phone in listOf("+fr-rFR", "+fr-rBE", "+fr-rCA", "+fr-rCH")) {
            check(phone, "fr", "23\u00A0déc., 16:02", "0 appel", "1 appel", "2 appels", "21 appels")
        }
    }

    /** So does Hindi, and its word is one for both. */
    @Test fun hindi() = check("+hi-rIN", "hi", "23\u00A0दिस॰, 16:02", "0 कॉल", "1 कॉल", "2 कॉल", "21 कॉल")

    /** Android's folder is the language's old code, "in"; a phone may give either. */
    @Test fun indonesian() {
        for (phone in listOf("+in-rID", "+b+id+ID")) {
            check(phone, "id", "23\u00A0Des, 16.02", "0 panggilan", "1 panggilan", "2 panggilan", "21 panggilan")
        }
    }

    /** Hebrew's folder has its old code too, and it counts two apart. */
    @Test fun hebrew() {
        for (phone in listOf("+iw-rIL", "+b+he+IL")) {
            check(phone, "he", "\u200F\u206723\u00A0בדצמ׳\u2069, \u206616:02\u2069", "0 שיחות", "1 שיחה", "2 שיחות", "21 שיחות")
            assertEquals(listOf("אחרי 1 יום", "אחרי 2 ימים", "אחרי 21 יום"), listOf(1, 2, 21).map { counted(R.plurals.settings_old_days, it) })
        }
    }

    /** Arabic and Persian are read from the right as well, and JemRec has
     *  neither: English. */
    @Test fun arabicIsEnglish() {
        for (phone in listOf("+ar-rEG", "+fa-rIR", "+ur-rPK")) {
            check(phone, "en", "23 Dec, 16:02", "0 calls", "1 call", "2 calls", "21 calls")
            assertFalse(phone, Words.rightToLeft())
        }
    }

    /** "And" with a space beside a Latin name, and none beside their own. */
    @Test fun chineseAndJapaneseLists() {
        for ((phone, latin, own) in listOf(
            Triple("+zh-rCN", "imo、Zoom 和 Jitsi Meet", "“文件名”和“标记”"),
            Triple("+ja-rJP", "imo、Zoom と Jitsi Meet", "「ファイル名」と「保護」"),
        )) {
            RuntimeEnvironment.setQualifiers(phone)
            assertEquals(latin, listed(listOf("imo", "Zoom", "Jitsi Meet")))
            assertEquals(own, listed(Regex("[“「].*?[”」]").findAll(own).map { it.value }.toList()))
        }
    }

    /** The next of the phone's languages, where JemRec has none of the first. */
    @Test fun theNextOfThePhonesLanguages() {
        for ((phone, language) in listOf("zh-TW,ja-JP" to "ja", "pl-PL,es-ES,en-US" to "es", "pl-PL,zh-HK" to "en", "ar-EG,he-IL" to "he")) {
            val app = RuntimeEnvironment.getApplication()
            @Suppress("DEPRECATION") // As the phone changes them, under the app.
            app.resources.updateConfiguration(
                Configuration(app.resources.configuration).apply { setLocales(LocaleList.forLanguageTags(phone)) },
                app.resources.displayMetrics,
            )
            assertEquals(phone, language, words(R.string.language))
        }
    }

    @Test fun traditionalChineseIsEnglish() {
        for (phone in listOf("+zh-rTW", "+zh-rHK", "+b+zh+Hant+TW")) {
            check(phone, "en", "23 Dec, 16:02", "0 calls", "1 call", "2 calls", "21 calls")
        }
    }
}
