package com.jemcik.jemrec.text

import com.jemcik.jemrec.R

/**
 * Which way a text reads, where two directions meet in a line. Android orders
 * a line by its letters: a phone number, a time or a Latin name in a Hebrew
 * line - and a Hebrew or Arabic name in an English one - took what stood
 * beside it along. "+44 7700 900461" was shown as "900461 7700 44+" in Hebrew;
 * in English "דנה · 16:02 · 4:12" had its times the wrong way round and
 * before the name (1.28; Signal's issue 14239, Fossify Phone's 307).
 *
 * Unicode's isolates say "this is one piece, with an order of its own"
 * (UAX #9, 2.4), on a screen and in a notification alike. [words], [counted],
 * [dotted] and the menus' names put them round every value by themselves; a
 * name, a number or a path that is drawn with no text of ours round it asks
 * for them itself.
 *
 * Only for showing: never in a file's name, a tag, the settings file, logcat
 * or a report. A search looks past them ([withoutMarks]).
 */
private const val LRI = '\u2066'
private const val RLI = '\u2067'
private const val FSI = '\u2068'
private const val PDI = '\u2069'
private const val RLM = '\u200F'
private const val LRM = '\u200E'
private const val ALM = '\u061C'

/** Whether JemRec's text now is written from right to left, by the language's
 *  own name for itself, so that one added later is on no list here. */
internal fun Words.rightToLeft(): Boolean =
    here().text(R.string.language_name, emptyArray()).firstOrNull(Char::isLetter)?.let { rightward(it.code) } == true

/** [value] kept whole and in its own order inside a text of JemRec's, or in a
 *  line of its own on a screen. The same string where there is nothing to
 *  keep: in every left-to-right language, all that has no Hebrew or Arabic
 *  letter. */
fun whole(value: String): String {
    val own = value.withoutStrays()
    val held = Held(own)
    return when {
        !held.hebrew && !held.latin && !(held.digits && held.others) -> own
        !Words.rightToLeft() -> if (held.hebrew) "$FSI$own$PDI" else own
        // A name of both, or one of JemRec's own sentences: "Wi-Fi." at the end
        // of one and "2 minutes" at the start of the next read as one Latin
        // piece otherwise.
        held.hebrew -> if (held.latin || held.digits) "$RLI$own$PDI" else own
        else -> "$LRI$own$PDI"
    }
}

/**
 * [text], one of JemRec's own with its places filled, with the marks it still
 * needs. No translation has to remember them.
 *
 * A screen of JemRec's goes by its language; a notification goes by the first
 * letter that is in no isolate, and where there is none by the PHONE's
 * language (AOSP TextDirectionHeuristics). So a Hebrew text is marked as read
 * from right to left where that letter is Latin - a sentence with "JemRec" at
 * its start had its end before its beginning - or there is none, as in two
 * sentences or a name, a time and a length, each in an isolate: with JemRec in
 * Hebrew on a phone in English, the second sentence was read first. Android's
 * own Hebrew has the same mark written into such texts (887 of its 6,117, read
 * 2026-12-27). And one in English with no letter is marked the other way, on a
 * phone read from right to left alone.
 *
 * And a number stays before its unit: "12 MB" was drawn "MB 12".
 */
internal fun ordered(text: String): String {
    val held = Held(text)
    return when (held.first) {
        First.LATIN -> if (held.hebrew) "$RLM${text.withUnits(held)}" else text
        First.HEBREW -> text.withUnits(held)
        First.NONE -> when {
            Words.rightToLeft() -> if (text.any { it in LRI..FSI }) "$RLM$text" else text
            else -> if (text.any { it.isDigit() || it in LRI..FSI } && Words.phoneRightToLeft()) "$LRM$text" else text
        }
    }
}

/**
 * A name or a number that is the whole title of a notification, or of the
 * player's. It is a line of its own there and goes by its own first letter, so
 * a name needs nothing - and a watch may draw an isolate as a square
 * (coredevices/mobileapp, issue 60). A number has no letter, and went by the
 * phone's language: "900461 7700 44+" in Hebrew, and in English on a phone in
 * Arabic. The mark in front is the one Android's own BidiFormatter puts there.
 */
internal fun titled(value: String): String {
    val own = value.withoutStrays()
    val number = own.any(Char::isDigit) && !own.hasLetters()
    return if (number && (Words.rightToLeft() || Words.phoneRightToLeft())) "$LRM$own" else own
}

/** A path or a file's name: from left to right whatever is in it, each folder
 *  after the one it is in and each part of a name after the one before it - a
 *  Hebrew one and a number after it changed places ("הקלטות/2026",
 *  "דנה_20261227"), in an English line too. In a sentence as well: [whole]
 *  leaves alone what is in an isolate already. */
fun leftToRight(path: String): String = when {
    path.any { rightward(it.code) } -> "$LRI${path.replace(BETWEEN_PARTS, "$0$LRM")}$PDI"
    path.isNotEmpty() && Words.rightToLeft() -> "$LRI$path$PDI"
    else -> path
}

/** What stands between folders, and between a caller, a number and a time in a
 *  file's name (recordings/FileNames.kt). */
private val BETWEEN_PARTS = Regex("[/@_]")

/** This shown text, or what is typed or pasted to look for it, without its
 *  marks: a date and its time have some between them in Hebrew. */
internal fun String.withoutMarks(): String = if (none(::isMark)) this else filterNot(::isMark)

private fun isMark(c: Char): Boolean = c in LRI..PDI || isLetterMark(c) || isEmbedding(c)

/** A mark that is read as a letter of its direction: the third is Arabic's. */
private fun isLetterMark(c: Char): Boolean = c == RLM || c == LRM || c == ALM

private fun isEmbedding(c: Char): Boolean = c in '\u202A'..'\u202E'

/**
 * This value without the marks that came with it and would undo ours: a number
 * pasted into a contact brings some along, and one with "read from the right"
 * in it was drawn "50-123-4567 972+" in English too; an isolate opened and not
 * closed, or closed and not opened, let what stood after the name into it. Our
 * own, always in pairs, stay.
 */
private fun String.withoutStrays(): String {
    if (none(::isMark)) return this
    val letters = hasLetters()
    val stray = BooleanArray(length) { i -> isEmbedding(this[i]) || !letters && isLetterMark(this[i]) }
    val open = ArrayDeque<Int>()
    forEachIndexed { i, c ->
        if (c in LRI..FSI) open.addLast(i)
        if (c == PDI && open.removeLastOrNull() == null) stray[i] = true
    }
    open.forEach { stray[it] = true }
    return filterIndexed { i, _ -> !stray[i] }
}

private fun String.hasLetters(): Boolean = codePoints().anyMatch(Character::isLetter)

private enum class First { NONE, LATIN, HEBREW }

/** What [text] has in no isolate: what one holds has been seen to already, and
 *  moves nothing beside it. "Hebrew" is any letter read from right to left. A
 *  mark counts as the letter it stands for, as Unicode has it: one that came at
 *  the end of a Latin name turned round the times after it. */
private class Held(text: String) {
    var hebrew = false
        private set
    var latin = false
        private set
    var digits = false
        private set
    var others = false
        private set

    /** The first letter or mark. */
    var first = First.NONE
        private set

    init {
        var inside = 0
        var i = 0
        while (i < text.length) {
            val c = text.codePointAt(i)
            i += Character.charCount(c)
            when {
                c in LRI.code..FSI.code -> inside++
                c == PDI.code -> if (inside > 0) inside--
                inside == 0 -> see(c)
            }
        }
    }

    private fun see(c: Int) {
        when {
            rightward(c) -> hebrew = true
            Character.isDigit(c) -> digits = true
            leftward(c) -> latin = true
            else -> others = true
        }
        if (first == First.NONE) first = if (rightward(c)) First.HEBREW else if (leftward(c)) First.LATIN else First.NONE
    }
}

/** A number and its Latin unit as one piece, but for one inside an isolate. */
private fun String.withUnits(held: Held): String =
    if (!held.latin || !held.digits) this
    else replace(NUMBER_AND_UNIT) { found ->
        val before = substring(0, found.range.first)
        if (before.count { it in LRI..FSI } > before.count { it == PDI }) found.value else "$LRI${found.value}$PDI"
    }

private val NUMBER_AND_UNIT = Regex("[0-9][0-9.,]*[ \u00A0][A-Za-z]+")

private fun leftward(c: Int): Boolean = Character.getDirectionality(c) == Character.DIRECTIONALITY_LEFT_TO_RIGHT

private fun rightward(c: Int): Boolean = when (Character.getDirectionality(c)) {
    Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> true
    else -> false
}
