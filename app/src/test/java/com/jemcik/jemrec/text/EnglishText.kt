package com.jemcik.jemrec.text

import com.jemcik.jemrec.R
import org.junit.rules.ExternalResource
import java.util.Locale

/**
 * JemRec's text for a test off the phone, where there are no resources: the
 * English files themselves, read as Android reads them. So such a test still
 * says the sentence the user sees, and fails when it changes.
 */
class EnglishText : ExternalResource() {
    override fun before() {
        Words.source = FromFiles
    }

    override fun after() {
        Words.source = null
    }

    private object FromFiles : Words.Source {
        private val strings = names(R.string::class.java)
        private val plurals = names(R.plurals::class.java)

        private fun names(ids: Class<*>) = ids.fields.associate { it.getInt(null) to it.name }

        override fun text(id: Int, args: Array<out Any>): String {
            val text = TextFiles.english.texts.getValue(strings.getValue(id))
            return if (args.isEmpty()) text else text.format(Locale.UK, *args)
        }

        override fun counted(id: Int, n: Int, args: Array<out Any>): String {
            val texts = TextFiles.english.counts.getValue(plurals.getValue(id))
            return ((if (n == 1) texts["one"] else null) ?: texts.getValue("other")).format(Locale.UK, *args)
        }

        override fun menu(menu: Menu): String? = null
    }
}
