package com.jemcik.jemrec.text

import com.jemcik.jemrec.contract.Repo
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The text files as they are written: res/values in one language. */
internal class TextFiles(private val folder: File) {
    private val roots: List<Element> by lazy {
        folder.listFiles { f -> f.name.startsWith("strings") && f.extension == "xml" }.orEmpty().sortedBy { it.name }
            .map { DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(it).documentElement }
    }

    private fun all(tag: String): List<Element> = roots.flatMap { root ->
        root.getElementsByTagName(tag).let { found -> (0 until found.length).map { found.item(it) as Element } }
    }

    /** Every <string>, by name, as Android reads it. */
    val texts: Map<String, String> by lazy { all("string").associate { it.getAttribute("name") to read(it.textContent) } }

    /** Names marked translatable="false". */
    val fixed: Set<String> by lazy { all("string").filter { it.getAttribute("translatable") == "false" }.map { it.getAttribute("name") }.toSet() }

    /** Every <plurals>, by name: quantity to text. */
    val counts: Map<String, Map<String, String>> by lazy {
        all("plurals").associate { plural ->
            val items = plural.getElementsByTagName("item")
            plural.getAttribute("name") to (0 until items.length).map { items.item(it) as Element }
                .associate { it.getAttribute("quantity") to read(it.textContent) }
        }
    }

    /** Names given twice, in one file or two. */
    val twice: Set<String> by lazy {
        (all("string") + all("plurals")).groupingBy { it.getAttribute("name") }.eachCount().filterValues { it > 1 }.keys
    }

    /** The texts as a screen has them, for a check that looks for one: the
     *  menus by their names here, and one of a thing counted as 1. */
    val shown: List<String> by lazy {
        val one = counts.values.flatMap { it.entries }.map { (quantity, text) -> if (quantity == "one") text.replace("%1\$s", "1") else text }
        (texts.values + one).map { text -> Regex("""\{(\w+)\}""").replace(text) { texts["menu_" + it.groupValues[1]] ?: it.value } }
    }

    companion object {
        val english by lazy { TextFiles(Repo.file("app/src/main/res/values")) }

        /** Every translation: its folder's name, and it. */
        val translations: Map<String, TextFiles> by lazy {
            Repo.file("app/src/main/res").listFiles { f -> f.isDirectory && Regex("values-[a-z]{2}(-r[A-Z]{2})?").matches(f.name) }
                .orEmpty().associate { it.name to TextFiles(it) }
        }

        /** The language of a folder, as Android tags one: "uk", "pt-BR" - and
         *  "id", whose folder has Indonesian's code of before 1989, "in": the
         *  one Android looks for (tried on Android 16 and 17, 2026-12-26). */
        fun languageOf(folder: String): String =
            folder.removePrefix("values-").replace("-r", "-").let { mapOf("in" to "id", "iw" to "he", "ji" to "yi")[it] ?: it }

        /** Each translation's language. */
        val languages: List<String> by lazy { translations.keys.map(::languageOf) }

        /** Those written from right to left. */
        val RIGHT_TO_LEFT: Set<String> by lazy {
            translations.filterValues { t ->
                t.texts.getValue("language_name").first(Char::isLetter).let(Character::getDirectionality) in
                    setOf(Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC)
            }.keys.map(::languageOf).toSet().also { check("he" in it) }
        }

        /** aapt's reading of a text: white space as one space unless in
         *  quotes, a backslash's escapes undone. */
        internal fun read(raw: String): String {
            val out = StringBuilder()
            var quoted = false
            var i = 0
            val s = raw.trim()
            while (i < s.length) {
                val c = s[i]
                when {
                    c == '\\' && i + 1 < s.length -> {
                        i++
                        when (s[i]) {
                            'n' -> out.append('\n')
                            't' -> out.append('\t')
                            'u' -> { out.append(s.substring(i + 1, i + 5).toInt(16).toChar()); i += 4 }
                            else -> out.append(s[i])
                        }
                    }
                    c == '"' -> quoted = !quoted
                    c.isWhitespace() && !quoted -> if (out.isEmpty() || out.last() != ' ') out.append(' ')
                    else -> out.append(c)
                }
                i++
            }
            return out.toString()
        }
    }
}

/** A character of Chinese or Japanese writing, where a line may be broken
 *  before or after any and words have no spaces between. */
internal fun isWide(c: Char): Boolean = when (Character.UnicodeScript.of(c.code)) {
    Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> true
    else -> c == 'ー'
}

/** A space beside a mark of Chinese's or Japanese's, which has its own room:
 *  what English's way of joining two texts leaves. */
internal fun spacedAsEnglish(text: String): Boolean =
    Regex("""[。！？，、；：」”）] | [。！？，、；：）」”（「“]""").containsMatchIn(text)
