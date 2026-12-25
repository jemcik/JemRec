package com.jemcik.jemrec.text

import android.app.Application
import android.content.res.Configuration
import android.content.res.Resources
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jemcik.jemrec.R
import java.util.Locale

/**
 * The text on a drawn screen, changed under it: English as the app has it,
 * then with every text of the files in marks, then a translation. [shown] is
 * Compose state, so whatever composed with a text composes again when it
 * changes and keeps the rest of the screen as it was - the same dialog open,
 * the same row unfolded.
 */
internal class SwitchedText(private val app: Application, private val before: Words.Source) : Words.Source {
    /** MARKED as itself; a language, as its files have it. */
    sealed interface Shown {
        data object English : Shown
        data object Marked : Shown
        data class Translated(val language: String) : Shown
    }

    var shown: Shown by mutableStateOf(Shown.English)

    private val translated = mutableMapOf<String, Resources>()
    private fun resources(language: String) = translated.getOrPut(language) {
        app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }).resources
    }

    override fun text(id: Int, args: Array<out Any>): String = when (val now = shown) {
        Shown.English -> before.text(id, args)
        Shown.Marked -> if (id == R.string.language) before.text(id, args) else OPEN + before.text(id, inMarks(args)) + CLOSE
        is Shown.Translated -> if (args.isEmpty()) resources(now.language).getString(id) else resources(now.language).getString(id, *args)
    }

    override fun counted(id: Int, n: Int, args: Array<out Any>): String = when (val now = shown) {
        Shown.English -> before.counted(id, n, args)
        Shown.Marked -> OPEN + before.counted(id, n, inMarks(args)) + CLOSE
        is Shown.Translated -> resources(now.language).getQuantityString(id, n, *args)
    }

    override fun menu(menu: Menu): String? = null

    private fun inMarks(args: Array<out Any>): Array<Any> = Array(args.size) { VALUE + args[it] + VALUE_END }

    companion object {
        // One character each, and none a font or a test uses.
        const val OPEN = "\u27E6"
        const val CLOSE = "\u27E7"
        const val VALUE = "\u27E8"
        const val VALUE_END = "\u27E9"

        /**
         * What of [text] came from no file: outside every mark, and the values
         * put into a text's places, which are data - a name, a time - or a
         * piece of a sentence left in the code. Only what has a letter.
         */
        fun unmarked(text: String): List<String> {
            val pieces = mutableListOf<String>()
            val piece = StringBuilder()
            fun cut() {
                if (piece.any(Char::isLetter)) pieces += piece.toString().trim()
                piece.clear()
            }
            // Within a text, or within a value - the innermost says which.
            val inside = ArrayDeque<Char>()
            for (c in text) {
                when (c.toString()) {
                    OPEN, VALUE -> { cut(); inside.addLast(c) }
                    CLOSE, VALUE_END -> { cut(); inside.removeLastOrNull() }
                    else -> if (inside.lastOrNull()?.toString() != OPEN) piece.append(c)
                }
            }
            cut()
            return pieces
        }
    }
}
