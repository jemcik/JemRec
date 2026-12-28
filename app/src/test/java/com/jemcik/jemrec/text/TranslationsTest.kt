package com.jemcik.jemrec.text

import com.jemcik.jemrec.contract.Repo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Every translation against the English, so that a text forgotten, a number
 * lost or a line left in English stops the build. CallVault found eight of
 * its languages 47 texts behind, unseen, and a translation without its "%1$s"
 * crashing in that language alone (its translation-coverage.gradle.kts, read
 * 2026-12-23). Android's lint checks some of this too; not the braces, the
 * menus or what is still English.
 */
class TranslationsTest {
    private val english = TextFiles.english

    /** What a translation is held to that is its language's own. */
    private class Rules(
        /** The quantities it counts by (CLDR, whole numbers). Android picks by
         *  them, and one left out shows the wrong word. */
        val quantities: Set<String>,
        /** What stands round a setting, a button or a menu named in a text. */
        val marks: String,
        /** Its own letters are not Latin: an English word left in is seen. */
        val latinLetters: Boolean = true,
        /** Chinese and Japanese: no spaces between words and sentences, and
         *  marks as wide as the characters. */
        val wide: Boolean = false,
        /** Named between the marks in another form than its own, by its first. */
        val quotedOtherwise: Set<String> = emptySet(),
        /** Texts the same as the English on purpose. */
        val sameOnPurpose: Set<String> = emptySet(),
        /** Menus whose name here is a word any text may use. */
        val ordinaryMenus: Set<String> = emptySet(),
    )

    private val rules = mapOf(
        "values-uk" to Rules(
            setOf("one", "few", "many", "other"), "«»", latinLetters = false,
            quotedOtherwise = setOf("Нещодавно видалених", "Самоперевірку", "Діагностиці", "Спершу питати"),
        ),
        "values-zh-rCN" to Rules(
            setOf("other"), "“”", latinLetters = false, wide = true,
            // Android's page of apps shown over others, and ColorOS's heading.
            quotedOtherwise = setOf("显示在其他应用的上层", "应用"),
        ),
        "values-ja" to Rules(
            setOf("other"), "「」", latinLetters = false, wide = true,
            quotedOtherwise = setOf("他のアプリの上に重ねて表示", "アプリ"),
            // vivo's switch, whose Japanese name no source gives.
            sameOnPurpose = setOf("phone_menu_background_startup"),
            // 制限, "limit": the phone's fixed dialing is 発信番号制限.
            ordinaryMenus = setOf("menu_restricted"),
        ),
        "values-es" to Rules(
            setOf("one", "many", "other"), "«»",
            sameOnPurpose = setOf(
                "header_mark_auto", "header_mark_months", "header_mark_days", "header_short_days",
                "calls_length_seconds", "answer_take_time", "answer_heard_no", "answer_sim_unnamed", "details_mono",
            ),
        ),
        "values-pt-rBR" to Rules(
            setOf("one", "many", "other"), "“”",
            // Zoom's setting.
            quotedOtherwise = setOf("Som original para músicos"),
            // The marks, the same letters; and the phone makers' switches whose
            // Portuguese name no source gives.
            sameOnPurpose = setOf(
                "header_mark_auto", "header_mark_months", "header_mark_days", "header_mark_delete",
                "header_mark_delete_after", "header_short_days", "calls_length_seconds", "answer_take_time",
                "answer_result_and_cleared", "filter_quoted", "menu_webcam",
                "phone_menu_system_optimization", "phone_menu_disable_monitoring",
                "phone_menu_monitoring", "phone_menu_background_startup", "details_mono",
            ),
        ),
        "values-it" to Rules(
            setOf("one", "many", "other"), "«»",
            // Android's page of apps shown over others.
            quotedOtherwise = setOf("Mostra sopra altre app"),
            sameOnPurpose = setOf(
                "header_mark_auto", "header_mark_months", "calls_length_seconds", "answer_take_time",
                "answer_heard_no", "answer_sim_unnamed", "answer_record_stop", "answer_result_and_cleared",
                "details_file", "details_mono", "details_stereo",
                "menu_webcam", "phone_menu_monitoring",
                "phone_menu_background_startup",
            ),
        ),
        "values-tr" to Rules(
            setOf("one", "other"), "“”",
            // Android's page of apps shown over others.
            quotedOtherwise = setOf("Diğer uygulamaların üzerinde göster"),
            // Android's own Turkish leaves "tethering" as it is; vivo's switch, whose Turkish name no source gives.
            sameOnPurpose = setOf("menu_usb_tethering", "phone_menu_background_startup", "details_mono", "details_stereo"),
        ),
        "values-hi" to Rules(setOf("one", "other"), "“”", latinLetters = false),
        "values-de" to Rules(
            setOf("one", "other"), "„“",
            // Android's page of apps shown over others, and Zoom's setting.
            quotedOtherwise = setOf("Über anderen Apps einblenden", "Originalton für Musiker"),
            sameOnPurpose = setOf(
                "header_mark_auto", "header_mark_months", "calls_length_seconds", "answer_take_time",
                "answer_sim_unnamed", "answer_result_and_cleared", "settings_group_debugging", "settings_theme_system", "menu_system", "menu_webcam",
                "phone_menu_version", "row_details",
            ),
        ),
        "values-fr" to Rules(
            setOf("one", "many", "other"), "«»",
            // Message, minute and clip are French words too.
            sameOnPurpose = setOf(
                "header_mark_auto", "list_multi_clips", "row_message", "filter_messages",
                "calls_play_message", "calls_channel_messages", "answer_messages_title",
                "answer_minutes", "file_minutes", "answer_sim_unnamed", "answer_result_and_cleared", "menu_webcam", "phone_menu_version", "details_mono",
            ),
        ),
        "values-in" to Rules(
            setOf("other"), "“”",
            // Android's page of apps shown over others, and Zoom's setting,
            // which Zoom has only in English.
            quotedOtherwise = setOf("Tampilkan di atas aplikasi lain", "Original sound for musicians"),
            sameOnPurpose = setOf("header_mark_auto", "menu_webcam", "settings_play_earpiece", "details_file", "details_folder", "details_mono", "details_stereo"),
        ),
        "values-iw" to Rules(
            setOf("one", "two", "other"), "''",
            // Android's page of apps shown over others, and its Quick Settings.
            quotedOtherwise = setOf("הצגה מעל אפליקציות אחרות", "הגדרות מהירות"),
            // vivo's switch, whose Hebrew name no source gives.
            sameOnPurpose = setOf("phone_menu_background_startup"),
            latinLetters = false,
        ),
    )

    private fun rulesOf(name: String) = rules[name] ?: error("Say what $name is held to, above")

    /** What [text] has between its language's marks. */
    private fun named(name: String, text: String): List<String> {
        val (open, close) = rulesOf(name).marks.toList()
        // French has a space of its own inside them.
        return Regex("$open([^$open$close]*)$close").findAll(text).map { it.groupValues[1].trim('\u00A0') }.toList()
    }

    /** Latin words a text in other letters may have: names, and what has no other form. */
    private val latinWords = setOf(
        "JemRec", "Android", "Wi-Fi", "WI-FI", "WLAN", "MB", "KB", "B", "kbps", "kHz", "OS", "USB", "GitHub", "Bluetooth", "ADB", "adb", "PIN", "SIM", "VoLTE", "G", "REC", "ON", "OFF",
        "WhatsApp", "Telegram", "Viber", "Google", "Meet", "imo", "Lite", "Zoom", "WeChat",
        "Honor", "OPPO", "OnePlus", "realme", "Xiaomi", "Galaxy", "S23", "iPhone", "Mac", "Windows",
        "MP3", "WAV", "M4A", "OGG", "m4a", "ogg",
        // "Build number" in Android's own Hebrew.
        "Build",
        // Folders on the phone.
        "Recordings", "Sounds", "CallRecord",
        // The switches some makers' phones show in English, beside the translation.
        "Disable", "system", "optimization", "permission", "Permission", "monitoring", "Background", "start-up",
        // The part of the page they are in, and the language to change the phone to for them.
        "Apps", "English",
        // Zoom's setting, which has no Hindi name; a card's list of numbers; Deck's display.
        "Original", "sound", "for", "musicians", "FDN", "LCD",
    )

    private val place = Regex("""%(\d+\$)?[-#+ 0,(]*\d*(\.\d+)?[a-zA-Z]""")
    private val token = Regex("""\{[^}]*\}""")

    private fun places(text: String) = place.findAll(text.replace("%%", "")).map { it.value }.toSet()
    private fun tokens(text: String) = token.findAll(text).map { it.value }.toSet()

    @Test fun thereIsATranslationToCheck() = assertTrue(TextFiles.translations.isNotEmpty())

    @Test fun everyTextIsTranslatedAndNoneIsLeftOver() = eachTranslation { name, t ->
        assertEquals("$name: not translated", emptySet<String>(), (english.texts.keys - english.fixed) - t.texts.keys)
        assertEquals("$name: not in English any more", emptySet<String>(), t.texts.keys - (english.texts.keys - english.fixed))
        assertEquals("$name: counted texts", english.counts.keys, t.counts.keys)
        assertEquals("$name: given twice", emptySet<String>(), t.twice)
    }

    @Test fun noEnglishTextIsGivenTwice() = assertEquals(emptySet<String>(), english.twice)

    /** Only "%1$s", numbered: a "%d" given a word crashes, and two places
     *  without numbers cannot change their order in a translation. */
    @Test fun placesAreNumberedAndTakeAnyValue() {
        val wrong = (listOf("values" to english) + TextFiles.translations.toList()).flatMap { (name, t) ->
            all(t).filter { (_, text) -> places(text).any { !Regex("%\\d\\\$s").matches(it) } }.map { "$name ${it.first}" }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun aTranslationKeepsEveryPlaceAndMenu() = eachTranslation { name, t ->
        for ((key, text) in t.texts) {
            val original = english.texts.getValue(key)
            assertEquals("$name $key: its places", places(original), places(text))
            assertEquals("$name $key: its menus", tokens(original), tokens(text))
        }
        for ((key, texts) in t.counts) {
            val original = english.counts.getValue(key).getValue("other")
            assertEquals("$name $key: how it counts", rulesOf(name).quantities, texts.keys)
            for ((quantity, text) in texts) {
                assertEquals("$name $key $quantity: its places", places(original), places(text))
                assertEquals("$name $key $quantity: its menus", tokens(original), tokens(text))
            }
        }
    }

    @Test fun englishCountsByOneAndOther() {
        for ((key, texts) in english.counts) assertEquals(key, setOf("one", "other"), texts.keys)
    }

    @Test fun everyMenuInBracesIsOneJemRecKnows() {
        val known = Menu.entries.map { it.token }.toSet()
        val unknown = all(english).flatMap { (key, text) -> (tokens(text) - known).map { "$key $it" } }
        assertEquals(emptyList<String>(), unknown)
    }

    /** Menus whose names are words any text may use: "System" is a theme too.
     *  noNameOfThePhonesIsWrittenOut looks for them. */
    private val ordinaryWords = setOf("menu_system", "menu_permissions")

    /** A menu's name is the phone's (Menu), never written out - in any
     *  language, its English name in a translation included. */
    @Test fun noMenuIsWrittenOut() {
        val wrong = (listOf("values" to english) + TextFiles.translations.toList()).flatMap { (name, t) ->
            val ordinary = ordinaryWords + rules[name]?.ordinaryMenus.orEmpty()
            val menus = (t.texts + english.texts.mapKeys { "${it.key} (English)" })
                .filterKeys { it.startsWith("menu_") && it.substringBefore(' ') !in ordinary }.values.toSet()
            // Not a name on a phone itself (phone_menu_...): a maker's own may
            // have Android's in it, as Xiaomi's "USB debugging (Security
            // settings)", and Chinese has Restricted, 受限, inside
            // Unrestricted, 不受限制.
            all(t).filter { "menu_" !in it.first }
                .flatMap { (key, text) -> menus.filter { alone(it, text) }.map { "$name $key: $it" } }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    /** [word] in [text] and not inside a longer one - which has no edges in
     *  Chinese and Japanese. */
    private fun alone(word: String, text: String) =
        // \p{M}: Hindi's vowel signs, which are no letters to Java.
        if (word.any(::isWide)) word in text else Regex("(?<![\\p{L}\\p{M}-])${Regex.escape(word)}(?![\\p{L}\\p{M}-])").containsMatchIn(text)

    /** Nor is a maker's menu or a button of Android's questions: a sentence has
     *  a place for it. Looked for between the marks a sentence names one with:
     *  "Allow" and "Version" are words too. */
    @Test fun noNameOfThePhonesIsWrittenOut() = eachTranslation { name, t ->
        val (phones, own) = t.texts.entries.partition { "menu_" in it.key }.let { (a, b) -> a.map { it.value }.toSet() to b.map { it.value }.toSet() }
        val wrong = all(t).flatMap { (key, text) ->
            named(name, text).filter { it in phones && it !in own }.map { "$key: $it" }
        }
        assertEquals("$name: written out", emptyList<String>(), wrong)
    }

    /** The phone's names, a maker's or a question's, are read in the phone's
     *  language (phoneName), never as a text of JemRec's own (words). */
    @Test fun aPhonesNameIsReadInThePhonesLanguage() {
        val code = Repo.appFiles().map { it.second }
        assertTrue(code.any { "phoneName(R.string.phone_menu_app_launch)" in it })
        assertEquals(emptyList<String>(), code.flatMap { text -> Regex("""\bwords\(\s*R\.string\.(phone_)?menu_\w+""").findAll(text).map { it.value } })
    }

    /** A setting, a button or a menu named inside a text has the very name it
     *  has on the screen, or the reader looks for one that is not there. */
    @Test fun whatATextNamesIsOnTheScreen() = eachTranslation { name, t ->
        val names = all(t).map { it.second.trimEnd('.', '…', '。') }.toSet() + rulesOf(name).quotedOtherwise
        val wrong = all(t).flatMap { (key, text) ->
            named(name, text)
                .filter { it !in names && !Regex("\\{\\w+\\}|%\\d\\\$s").matches(it.substringAfter('„').substringBefore('“')) }
                .map { "$key: $it" }
        }
        assertEquals("$name: named, and nowhere on the screen", emptyList<String>(), wrong)
    }

    /** A setting is named in several places - Settings, its own screen, the
     *  list an import shows - each a text of its own. Its screen's title may
     *  be a part of the name: the bar has one line (OneLineTest). */
    @Test fun aSettingHasOneNameEverywhere() = eachTranslation { name, t ->
        val settings = english.texts.filterKeys { Regex("(settings|answer)_.*_title").matches(it) }.values.toSet()
        val wrong = english.texts.filter { (key, text) -> text in settings && !key.startsWith("plan_waits_") }.entries
            .groupBy({ it.value }, { it.key })
            .filterValues { keys ->
                val (titles, others) = keys.filter { it in t.texts }.partition { it.startsWith("title_") }
                val names = others.map(t.texts::getValue).toSet()
                names.size > 1 || titles.any { title -> names.none { it.contains(t.texts.getValue(title), ignoreCase = true) } }
            }
        assertEquals("$name: one setting, more than one name", emptyMap<String, List<String>>(), wrong)
    }

    @Test fun nothingIsLeftInEnglish() = eachTranslation { name, t ->
        val same = all(t).filter { (key, text) ->
            key.substringBefore(' ') !in rulesOf(name).sameOnPurpose && key != "language" && !key.startsWith("date_") && all(english).any { it.first == key && it.second == text } &&
                text.replace(place, "").any { it.isLetter() }
        }.filter { (_, text) -> !latinWords.containsAll(latin(text)) }
        assertEquals("$name: the same as the English", emptyList<Any>(), same)
        if (!rulesOf(name).latinLetters) {
            val words = all(t).filter { it.first != "language" && !it.first.startsWith("date_") }.mapNotNull { (key, text) ->
                // A menu whose name on the phone no source gives has the
                // English one after it, in brackets.
                val own = if (key.startsWith("phone_menu_")) text.replace("(${english.texts[key]})", "") else text
                (latin(own) - latinWords).ifEmpty { null }?.let { "$key: $it" }
            }
            assertEquals("$name: English words", emptyList<String>(), words)
        }
    }

    /** A setting is named between the language's own marks and no other's:
     *  what stands between a stranger's is looked at by no test here. Inside
     *  «» Ukrainian has „“. */
    @Test fun onlyItsOwnMarksAreUsed() = eachTranslation { name, t ->
        val own = rulesOf(name).marks + if (name == "values-uk") "„“" else ""
        val others = "«»“”„「」『』‹›\"".filter { it !in own }
        val wrong = all(t).filter { (key, text) -> "menu_" !in key && text.any { it in others } }.map { "${it.first}: ${it.second}" }
        assertEquals("$name: another language's marks", emptyList<String>(), wrong)
    }

    /** Chinese and Japanese: nothing between sentences, and none of the
     *  narrow marks of English in a text that has a character. */
    @Test fun wideLettersHaveWideMarks() = eachTranslation { name, t ->
        if (!rulesOf(name).wide) return@eachTranslation
        // A name on a phone is written as the phone writes it.
        val wrong = all(t).filter { (key, text) -> "menu_" !in key && (spacedAsEnglish(text) || narrow(text)) }.map { "${it.first}: ${it.second}" }
        for (text in listOf("好 ", "好。 好", "好 （好")) assertEquals(text, text != "好 ", spacedAsEnglish(text))
        for (text in listOf("好.", "%1\$s好.", "好 JemRec.", "{menu}, 好", "好 (5)")) assertTrue(text, narrow(text))
        for (text in listOf("好。", "%1\$s.", "好 .m4a 好", "好 12:30")) assertTrue(text, !narrow(text))
        assertEquals("$name: a space after a mark, or a narrow mark", emptyList<String>(), wrong)
        assertEquals("$name: two sentences", "%1\$s%2\$s", t.texts["text_then"])
    }

    private fun narrow(text: String) = text.any(::isWide) &&
        // A file's ending, a number and a time are written so in every language.
        Regex("[,.!?;:()]").containsMatchIn(text.replace(place, "").replace(Regex("""\.(m4a|ogg)\b|(?<=\d)[.:](?=\d)"""), ""))

    /**
     * Turkish: an ending rhymes with the word it stands on - "Ali'ye",
     * "Ayşe'ye", "3'te", "4'te", "6'da" - and a place holds any word. So none
     * stands on one: another app had 18 such texts, wrong for about half of
     * all names (Soundscape's translation notes, 2026-09-25). A noun after the
     * place carries it.
     */
    @Test fun noTurkishEndingStandsOnAPlace() {
        for (text in listOf("%1\$s'e", "%1\$s’de", "“%1\$s”’ı", "{system}'den", "%1\$sde", "%1\$s de var", "“{system}” mi")) assertTrue(text, ending(text))
        for (text in listOf("%1\$s adlı kişi", "“{system}” ayarı", "%1\$s, %2\$s", "%1\$s dakika", "%1\$s ile", "%1\$s devam ediyor", "%1\$s MB")) assertTrue(text, !ending(text))
        val t = TextFiles.translations["values-tr"] ?: return
        assertEquals(emptyList<String>(), all(t).filter { ending(it.second) }.map { "${it.first}: ${it.second}" })
    }

    private fun ending(text: String) =
        Regex("""(%\d\${'$'}s|\{\w+\})[”’]?(['’]\p{L}|\p{L}| (de|da|te|ta|mi|mı|mu|mü|ki)(?!\p{L}))""").containsMatchIn(text)

    /**
     * Hebrew: "in", "to", "the", "and" are one letter written together with the
     * next word, and with a hyphen before a Latin one: "בגלקסי", "ב-WhatsApp". A
     * place holds either, so none stands on one; a word does ("בשעה %1$s").
     */
    @Test fun noHebrewLetterStandsOnAPlace() {
        for (text in listOf("ב%1\$s", "ל-%1\$s", "שיחה מ-%1\$s", "ב'{system}'", "וב-{system}", "(ל%1\$s)", "ל\u05BE%1\$s")) assertTrue(text, prefixed(text))
        for (text in listOf("בשעה %1\$s", "של %1\$s", "'{system}'", "%1\$s, %2\$s", "אל '%1\$s'", "- %1\$s")) assertTrue(text, !prefixed(text))
        val t = TextFiles.translations["values-iw"] ?: return
        assertEquals(emptyList<String>(), all(t).filter { prefixed(it.second) }.map { "${it.first}: ${it.second}" })
    }

    private fun prefixed(text: String) =
        Regex("""(?<!\p{IsHebrew})[בלמהושכ]{1,3}[-\u05BE'״]*(%\d\${'$'}s|\{\w+\})""").containsMatchIn(text)

    /**
     * Hebrew: two Latin words, or a Latin word and a number, over a comma or
     * the end of a sentence are drawn as one Latin piece, from left to right,
     * and the second is read first. A Hebrew word between them keeps them
     * apart. (A place is kept whole by itself, ReadingOrder.kt - but for a
     * number, which has nothing round it: "ב-Android: 3" was drawn "Android: 3-ב".) Nor is any
     * mark that has no look of its own in a text: the code puts them there.
     */
    @Test fun hebrewKeepsLatinWordsApart() {
        for (text in listOf("ב-JemRec, Android 13", "ב-Wi-Fi. JemRec יפעל", "Android - 12 דקות", "ב-Android: %1\$s")) assertTrue(text, runTogether(text))
        for (text in listOf("Android 13", "Wi-Fi", "JemRec, גם Android", "%1\$s, Android", "Android %1\$s", "Android של %1\$s", "WhatsApp (imo)", "16:02")) assertTrue(text, !runTogether(text))
        val t = TextFiles.translations["values-iw"] ?: return
        val texts = all(t).filter { "menu_" !in it.first && !it.first.startsWith("date_") }
        assertEquals(emptyList<String>(), texts.filter { runTogether(it.second) }.map { "${it.first}: ${it.second}" })
        assertEquals(emptyList<String>(), texts.filter { (_, text) -> text.any { it in '\u200E'..'\u200F' || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' } }.map { it.first })
    }

    private fun runTogether(text: String) =
        Regex("""[A-Za-z]['״)]*(?:[,.;:!?]\s*| - | · )1""").containsMatchIn(text.replace(place, "1").replace(token, "ה")) ||
            Regex("""[A-Za-z0-9]['״)]*(?:[,.;:!?]\s+| - | · )['״(]*[A-Za-z0-9]""").containsMatchIn(text.replace(place, "ה").replace(token, "ה"))

    /** French: a space that does not break before : ; ? ! and inside « », or a
     *  line begins with the mark alone. U+00A0, which JemRec's fonts have; not
     *  the narrow U+202F, which they do not. */
    @Test fun frenchMarksKeepTheirSpace() {
        for (text in listOf("Supprimer ?", "Supprimer?", "« Oui »", "«\u00A0Oui»", "Oui\u202F!")) assertTrue(text, badlySpaced(text))
        for (text in listOf("Supprimer\u00A0?", "«\u00A0Oui\u00A0»", "à 16:02", "%1\$s:%2\$s", "Quoi\u00A0?!")) assertTrue(text, !badlySpaced(text))
        val t = TextFiles.translations["values-fr"] ?: return
        assertEquals(emptyList<String>(), all(t).filter { it.first != "date_time" && badlySpaced(it.second) }.map { "${it.first}: ${it.second}" })
    }

    private fun badlySpaced(text: String) =
        Regex("""(^|[^\u00A0?!])[;?!»]|(^|[^\u00A0\ds]):|(?<=[\ds]):(?![\d%])|«[^\u00A0]|\u202F""").containsMatchIn(text)

    /** The details' last words of the sound wrap, and "kbit/s" is one word: in
     *  Multitrack's French a line ended in "24 kbit/". */
    @Test fun theBitratesUnitStaysOnOneLine() {
        eachTranslation { name, t ->
            val text = t.texts.getValue("details_kbps")
            assertTrue("$name: $text", '\u00A0' in text && !Regex("/(?!\u2060)").containsMatchIn(text))
        }
    }

    /** A pattern's letters are the formatter's: one that is a word's own, not
     *  between quotes, would throw as the details open. */
    @Test fun theDateWithItsYearIsAPattern() {
        eachTranslation { name, t ->
            val locale = Locale.forLanguageTag(t.texts.getValue("language"))
            val day = SimpleDateFormat(t.texts.getValue("date_day_and_year").replace("\\'", "'"), locale).format(Date(1_792_800_000_000L))
            assertTrue("$name: $day", "2026" in day && ' ' !in day && Regex("(?<!\\d)\\d{1,2}(?!\\d)").containsMatchIn(day))
        }
    }

    /** Android takes a bare apostrophe for a quote: "\'" or "’". */
    @Test fun apostrophesAreEscaped() {
        val wrong = Repo.file("app/src/main/res").walk().filter { it.name.startsWith("strings") && it.extension == "xml" }.flatMap { file ->
            file.readText().replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "").lines()
                .filter { Regex("""(?<!\\)'""").containsMatchIn(it.replace(Regex("<[^>]*>"), "")) }.map { "${file.parentFile?.name}/${file.name}: ${it.trim()}" }
        }.toList()
        assertEquals(emptyList<String>(), wrong)
    }

    /** What a file says of itself is what its folder is, and the build ships it. */
    @Test fun eachLanguageIsNamedAndShipped() {
        assertEquals("en", english.texts["language"])
        val shipped = Regex("""localeFilters \+= listOf\(([^)]*)\)""").find(Repo.text("app/build.gradle.kts"))!!.groupValues[1]
            .split(",").map { it.trim().trim('"') }
        assertEquals((listOf("en") + TextFiles.translations.keys.map { it.removePrefix("values-") }).sorted(), shipped.filter { it != "en-rXA" }.sorted())
        eachTranslation { name, t -> assertEquals(TextFiles.languageOf(name), t.texts["language"]) }
        // And is looked at: its pictures are kept (TranslatedScreenshots).
        for (language in TextFiles.languages) {
            assertTrue(language, Repo.file("app/src/test/screenshots/${language.substringBefore('-')}-home.png").exists())
        }
    }

    private fun latin(text: String): Set<String> =
        Regex("[A-Za-z][A-Za-z0-9-]*").findAll(text.replace(place, " ").replace(token, " ")).map { it.value.trimEnd('-') }.toSet()

    private fun all(t: TextFiles): List<Pair<String, String>> =
        t.texts.toList() + t.counts.flatMap { (key, texts) -> texts.map { "$key ${it.key}" to it.value } }

    private fun eachTranslation(check: (String, TextFiles) -> Unit) = TextFiles.translations.forEach { (name, t) -> check(name, t) }
}
