package com.jemcik.jemrec.text

import com.jemcik.jemrec.contract.Repo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The code gives each text exactly the values it has places for. Nothing else
 * would say so: Android's lint checks getString, not words(), and one value
 * too few crashes only where that text is shown, one too many is lost.
 */
class TextCallsTest {
    private val texts = TextFiles.english

    private fun placesOf(name: String, plural: Boolean): Int {
        val all = if (plural) texts.counts.getValue(name).values.toList() else listOf(texts.texts.getValue(name))
        return all.flatMap { text -> Regex("""%(\d)\$""").findAll(text).map { it.groupValues[1].toInt() } }.maxOrNull() ?: 0
    }

    /** What stands between the bracket at [open] and its own closing one,
     *  split at the commas between values. */
    private fun values(code: String, open: Int): List<String> {
        val out = mutableListOf(StringBuilder())
        var depth = 0
        var i = open
        while (i < code.length) {
            val c = code[i]
            if (c == '"') {
                val end = endOfString(code, i)
                out.last().append(code, i, end)
                i = end
                continue
            }
            if (c in "([{") depth++
            if (c in ")]}") depth--
            if (depth == 0) break
            if (c == ',' && depth == 1) out += StringBuilder() else if (i > open) out.last().append(c)
            i++
        }
        return out.map { it.toString().trim() }.filter { it.isNotEmpty() }
    }

    private fun endOfString(code: String, from: Int): Int {
        var i = from + 1
        while (i < code.length && code[i] != '"') {
            if (code[i] == '\\') i++
            else if (code.startsWith("\${", i)) {
                var depth = 0
                do {
                    if (code[i] == '{') depth++
                    if (code[i] == '}') depth--
                    i = if (code[i] == '"') endOfString(code, i) else i + 1
                } while (depth > 0 || code[i - 1] == '$')
                continue
            }
            i++
        }
        return i + 1
    }

    @Test fun everyCallGivesATextItsValues() {
        val wrong = mutableListOf<String>()
        var calls = 0
        for ((file, code) in Repo.appFiles()) {
            val seen = mutableSetOf<Int>()
            for (call in Regex("""\b(words|counted)\(""").findAll(code)) {
                val counted = call.groupValues[1] == "counted"
                val given = values(code, call.range.last)
                val first = given.firstOrNull() ?: continue
                val from = code.indexOf(first, call.range.last)
                for (id in Regex("""R\.(string|plurals)\.(\w+)""").findAll(first)) {
                    calls++
                    seen += from + id.range.first
                    val places = placesOf(id.groupValues[2], counted)
                    val values = if (counted) (given.size - 2).let { if (it == 0) 1 else it } else given.size - 1
                    if (places != values && !(counted && places == 0 && given.size == 2) && given.none { it.startsWith("*") }) {
                        wrong += "$file: ${id.value} has $places places and is given $values"
                    }
                }
            }
            // A text named anywhere else is read later, with no values.
            for (id in Regex("""R\.(string|plurals)\.(\w+)""").findAll(code)) {
                val plural = id.groupValues[1] == "plurals"
                if (id.range.first !in seen && placesOf(id.groupValues[2], plural) > (if (plural) 1 else 0)) {
                    wrong += "$file: ${id.value} has places, and is named outside words()"
                }
            }
        }
        assertEquals(emptyList<String>(), wrong)
        assertTrue("found $calls calls, of over a thousand", calls > 1000)
    }

    /**
     * No text is read once and kept for as long as the process lives: in a
     * file's own `val`, an object's or an enum's constant, it would stay in
     * the language of then after the phone's was changed. The header's taps
     * were, as an enum's constants; the marked screens found them
     * (ScreenTest, 2026-12-23).
     */
    @Test fun noTextIsReadOnceAndKept() {
        assertTrue("the app's files read", Repo.appFiles().size > 100)
        val kept = Repo.appFiles().flatMap { (file, code) -> readOnce(code).map { "$file: $it" } }
        assertEquals(emptyList<String>(), kept)
    }

    /** The test reads code well enough to find one. */
    @Test fun aTextReadOnceIsFound() {
        val code = """
            enum class Tap(val says: String? = null) {
                NONE,
                /** Asks again. */
                ALLOW(words(R.string.a)),
                LATER(R.string.b) { override fun f() = words(R.string.c) },
            }
            val TITLE = words(R.string.d)
            val now: String get() = words(R.string.e)
            fun title(n: Int) =
                words(R.string.f, n)
            object One {
                private val lazily by lazy { words(R.string.g) }
                val made = listOf(
                    words(R.string.h),
                )
                val later = { words(R.string.i) }
                private val drawn by lazy {
                    words(R.string.p)
                }
                init {
                    keep(words(R.string.q))
                }
                fun said(): String {
                    val here = words(R.string.j)
                    return here
                }
            }
            class Each { val own = words(R.string.k) }
            class Screen {
                val own = words(R.string.l)
                private companion object {
                    val KEPT = words(R.string.m)
                    val asked get() = words(R.string.n)
                }
            }
            internal enum class Kind(
                val says: String,
            ) {
                ONE(words(R.string.o)),
            }
        """.trimIndent()
        assertEquals(listOf("a", "d", "g", "h", "p", "q", "m", "o"), readOnce(code).map { it.substringAfter("R.string.").take(1) })
    }

    /** The lines of [code] that read a text as the file, an object or an enum
     *  is made: in what a `val` or a constant there is given. */
    private fun readOnce(code: String): List<String> {
        val kept = mutableListOf<String>()
        // What encloses a line, outermost first: whether what is declared
        // right in it is made once. The innermost tells: a class's companion
        // is one, whatever the class is.
        val around = ArrayDeque<Boolean>()
        var declared = ""
        for (line in code.lines()) {
            val said = line.trim()
            if (said.isEmpty() || COMMENT.any(said::startsWith)) continue
            val once = around.lastOrNull() ?: true
            if (line.length - line.trimStart().length == 4 * around.size && said[0] !in ")]}") declared = ""
            declared += line
            val reads = READS.find(line)
            if (reads != null && once) {
                // Up to the text: a function's or a getter's is read each
                // time it is asked, as a lambda's is, but `by lazy`'s once.
                val before = declared.dropLast(line.length) + line.take(reads.range.first)
                val lambda = before.contains('{') && !before.contains(Regex("""by lazy\s*\{[^{]*$"""))
                if (!lambda && !before.contains(Regex("""\b(fun|get\(\))"""))) kept += said
            }
            for (c in line.replace(Regex(""""(\\.|[^"\\])*""""), "")) {
                if (c == '{') around.addLast(ONCE.containsMatchIn(declared) || once && RUN_ONCE.containsMatchIn(line))
                if (c == '}') around.removeLastOrNull()
            }
        }
        return kept
    }

    /** No text is kept that nothing shows: it would be translated for nothing. */
    @Test fun everyTextIsUsed() {
        val used = Regex("""R\.(string|plurals)\.(\w+)""").findAll(Repo.app).map { it.groupValues[2] }.toSet() +
            Regex("""@string/(\w+)""").findAll(Repo.text("app/src/main/AndroidManifest.xml")).map { it.groupValues[1] }
        assertEquals(emptySet<String>(), (texts.texts.keys + texts.counts.keys) - used - "language")
    }

    private companion object {
        val READS = Regex("""\b(words|counted|listed|strung)\(""")
        val ONCE = Regex("""^\s*((private|internal|data|companion|sealed) )*(enum class|object)\b""")
        val RUN_ONCE = Regex("""\b(by lazy|init)\s*\{$""")
        val COMMENT = listOf("*", "//", "/*")
    }
}
