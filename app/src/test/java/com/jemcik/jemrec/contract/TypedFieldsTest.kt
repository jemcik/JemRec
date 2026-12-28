package com.jemcik.jemrec.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every field something is typed into goes by what is typed (`asTyped()`,
 *  ui/LeftToRight.kt): in Hebrew "+972" was drawn "972+". What that does is
 *  measured on the search (RightToLeftTest); the test call's number is in a
 *  dialog that never comes to rest, where no test can type. */
class TypedFieldsTest {
    @Test fun eachGoesByWhatIsTyped() {
        val fields = Repo.appFiles().flatMap { (file, text) ->
            Regex("""\b(?:Basic|Outlined)?TextField\(""").findAll(text).map { "$file: ${it.value}" to arguments(text, it.range.last) }
        }
        assertTrue("found ${fields.size}", fields.size >= 2)
        assertEquals(emptyList<String>(), fields.filter { ".asTyped()" !in it.second }.map { it.first })
    }

    private fun arguments(text: String, open: Int): String {
        var depth = 0
        for (i in open until text.length) {
            if (text[i] == '(') depth++
            if (text[i] == ')' && --depth == 0) return text.substring(open, i)
        }
        return text.substring(open)
    }
}
