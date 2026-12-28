package com.jemcik.jemrec.ui.screens

import androidx.compose.ui.text.MultiParagraph
import androidx.compose.ui.text.style.ResolvedTextDirection

/**
 * Whether what is read from left to right stands so on the screen, and what is
 * read from right to left the other way round, whichever way the line itself
 * reads (text/ReadingOrder.kt). Read off where each letter was drawn: the
 * string is the same whether it is drawn right or not.
 */
internal object DrawnOrder {
    /** A phone number, a time, a size, a file, a Latin name of one word or
     *  more. Not over a "·", an arrow or one of the marks, which part things. */
    private val LEFT_TO_RIGHT = Regex("""[A-Za-z0-9+](?:[^\p{IsHebrew}\p{IsArabic}\u2066-\u2069\u200F·←→\n]*[A-Za-z0-9])?""")
    private val RIGHT_TO_LEFT = Regex("""[\p{IsHebrew}\p{IsArabic}](?:[\p{IsHebrew}\p{IsArabic} ]*[\p{IsHebrew}\p{IsArabic}])?""")

    /** What has no place of its own: a mark over a letter, a place to break at. */
    private val UNSEEN = setOf(Character.NON_SPACING_MARK.toInt(), Character.FORMAT.toInt())

    /** The parts of [text], drawn as [lines], that stand in the wrong order: a
     *  part that goes on in the next line is measured in each, and a line cut
     *  short up to where it is cut. */
    fun wrong(text: String, lines: MultiParagraph): List<String> {
        val wrong = mutableListOf<String>()
        // Where a letter begins. Not its middle: Compose gives the last one
        // before a line's break the far edge of the line for its end.
        fun start(at: Int) = lines.getBoundingBox(at).let { if (RIGHT_TO_LEFT.matches(text.substring(at, at + 1))) it.right else it.left }
        val drawn = (0 until lines.lineCount).map { lines.getLineStart(it) until minOf(lines.getLineEnd(it, visibleEnd = true), text.length) }
        fun runs(part: IntRange, rightward: Boolean) = drawn.forEach { line ->
            val at = part.filter { it in line && !text[it].isWhitespace() && Character.getType(text[it]) !in UNSEEN }.map(::start)
            if (at.zipWithNext().any { (a, b) -> if (rightward) b < a - 0.5f else b > a + 0.5f }) wrong += text.substring(part)
        }
        LEFT_TO_RIGHT.findAll(text).forEach { runs(it.range, rightward = true) }
        RIGHT_TO_LEFT.findAll(text).forEach { runs(it.range, rightward = false) }

        // "Olivia Bennett · 16:02 · 4:12": the parts follow each other the way the line reads.
        val dots = text.indices.filter { text[it] == '·' }
        if (dots.isNotEmpty()) for (line in drawn) {
            val parts = (listOf(-1) + dots + text.length).zipWithNext { a, b -> (a + 1 until b).filter { it in line && text[it].isLetterOrDigit() } }.filter { it.isNotEmpty() }
            if (parts.isEmpty()) continue
            val places = parts.map { part -> part.map(::start).average() }
            val rightward = lines.getParagraphDirection(line.first) == ResolvedTextDirection.Ltr
            if (places.zipWithNext().any { (a, b) -> if (rightward) b < a else b > a }) wrong += "its parts: $text"
        }
        return wrong
    }
}
