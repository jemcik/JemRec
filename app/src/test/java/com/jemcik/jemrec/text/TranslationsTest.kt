package com.jemcik.jemrec.text

import com.jemcik.jemrec.contract.Repo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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

    /** The quantities each language counts by (CLDR, whole numbers). Android
     *  picks by them, and one left out shows the wrong word. */
    private val quantities = mapOf(
        "values-uk" to setOf("one", "few", "many", "other"),
    )

    /** Texts that are the same in a translation on purpose. */
    private val sameInAll = setOf<String>()

    /** Latin words a Cyrillic text may have: names, and what has no other form. */
    private val latinWords = setOf(
        "JemRec", "Android", "Wi-Fi", "WI-FI", "USB", "GitHub", "Bluetooth", "ADB", "adb", "PIN", "SIM", "VoLTE", "G", "REC",
        "WhatsApp", "Telegram", "Viber", "Google", "Meet", "imo", "Lite", "Zoom", "WeChat",
        "Honor", "OPPO", "OnePlus", "realme", "Xiaomi", "Galaxy", "S23", "iPhone", "Mac", "Windows",
        "MP3", "WAV", "M4A", "OGG", "m4a", "ogg",
        // Folders on the phone.
        "Recordings", "Sounds", "CallRecord",
        // The switches some makers' phones show in English, beside the translation.
        "Disable", "system", "optimization", "permission", "Permission", "monitoring",
    )

    /** Where a text names a setting, a button or a menu between « and », in
     *  another form than its own: what is quoted, by its first form. */
    private val quotedOtherwise = mapOf(
        "values-uk" to setOf("Нещодавно видалених", "Самоперевірку", "Діагностиці", "Спершу питати"),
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
            assertEquals("$name $key: how it counts", quantities[name] ?: error("Say how $name counts, above"), texts.keys)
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
            val menus = (t.texts + english.texts.mapKeys { "${it.key} (English)" })
                .filterKeys { it.startsWith("menu_") && it.substringBefore(' ') !in ordinaryWords }.values.toSet()
            all(t).filter { !it.first.startsWith("menu_") && it.first != ANOTHER_SWITCH }
                .flatMap { (key, text) -> menus.filter { Regex("(?<![\\p{L}-])${Regex.escape(it)}(?![\\p{L}-])").containsMatchIn(text) }.map { "$name $key: $it" } }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    /** Nor is a maker's menu or a button of Android's questions: a sentence has
     *  a place for it. Looked for between « and », as a sentence names one:
     *  "Allow" and "Version" are words too. */
    @Test fun noNameOfThePhonesIsWrittenOut() = eachTranslation { name, t ->
        val (phones, own) = t.texts.entries.partition { "menu_" in it.key }.let { (a, b) -> a.map { it.value }.toSet() to b.map { it.value }.toSet() }
        val wrong = all(t).flatMap { (key, text) ->
            Regex("«([^«»]*)»").findAll(text).map { it.groupValues[1] }.filter { it in phones && it !in own }.map { "$key: $it" }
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
        val names = all(t).map { it.second.trimEnd('.', '…') }.toSet() + quotedOtherwise.getValue(name)
        val wrong = all(t).flatMap { (key, text) ->
            Regex("«([^«»]*)»").findAll(text).map { it.groupValues[1] }
                .filter { it !in names && !Regex("\\{\\w+\\}|%\\d\\\$s").matches(it.substringAfter('„').substringBefore('“')) }
                .map { "$key: $it" }
        }
        assertEquals("$name: named, and nowhere on the screen", emptyList<String>(), wrong)
    }

    /** A setting is named in several places - Settings, its own screen, the
     *  list an import shows - each a text of its own. */
    @Test fun aSettingHasOneNameEverywhere() = eachTranslation { name, t ->
        val settings = english.texts.filterKeys { Regex("(settings|answer)_.*_title").matches(it) }.values.toSet()
        val wrong = english.texts.filter { (key, text) -> text in settings && !key.startsWith("plan_waits_") }.entries
            .groupBy({ it.value }, { it.key })
            .filterValues { keys -> keys.mapNotNull { t.texts[it] }.toSet().size > 1 }
        assertEquals("$name: one setting, more than one name", emptyMap<String, List<String>>(), wrong)
    }

    @Test fun nothingIsLeftInEnglish() = eachTranslation { name, t ->
        val same = all(t).filter { (key, text) ->
            key !in sameInAll && key != "language" && !key.startsWith("date_") && all(english).any { it.first == key && it.second == text } &&
                text.replace(place, "").any { it.isLetter() }
        }.filter { (_, text) -> !latinWords.containsAll(latin(text)) }
        assertEquals("$name: the same as the English", emptyList<Any>(), same)
        if (name == "values-uk") {
            val words = all(t).filter { it.first != "language" && !it.first.startsWith("date_") }.mapNotNull { (key, text) -> (latin(text) - latinWords).ifEmpty { null }?.let { "$key: $it" } }
            assertEquals("$name: English words", emptyList<String>(), words)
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
        eachTranslation { name, t -> assertEquals(name.removePrefix("values-").replace("-r", "-"), t.texts["language"]) }
    }

    private companion object {
        /** Xiaomi's "USB debugging (Security settings)", a switch beside
         *  Android's own, which has Android's name in its own. */
        const val ANOTHER_SWITCH = "phone_menu_usb_debugging_security"
    }

    private fun latin(text: String): Set<String> =
        Regex("[A-Za-z][A-Za-z0-9-]*").findAll(text.replace(place, " ").replace(token, " ")).map { it.value.trimEnd('-') }.toSet()

    private fun all(t: TextFiles): List<Pair<String, String>> =
        t.texts.toList() + t.counts.flatMap { (key, texts) -> texts.map { "$key ${it.key}" to it.value } }

    private fun eachTranslation(check: (String, TextFiles) -> Unit) = TextFiles.translations.forEach { (name, t) -> check(name, t) }
}
