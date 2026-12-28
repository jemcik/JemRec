package com.jemcik.jemrec.text

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import com.jemcik.jemrec.R
import java.util.Locale

/**
 * JemRec's text, from res/values and its translations, for all of its code:
 * a screen, a notification built with no screen up, a plain function a test
 * calls off the phone.
 *
 * Read from the application's own resources, so nothing has to be handed a
 * Context for a word. Android keeps those in the right language by itself:
 * measured on Android 12, 13, 16 and 17 (2026-12-23), a service, a receiver
 * and a process with no screen each read the new language after the phone's
 * was changed, and on 13 and later after JemRec's own was
 * (developer.android.com/guide/topics/resources/app-languages). A list of
 * languages of JemRec's own would need more: CallVault's made notifications
 * come out in the wrong one until each was given a context of its own.
 *
 * What is NOT here stays English on purpose: the log, the reports copied for
 * GitHub and Diagnostics, so that what a user sends can be read.
 */
object Words {
    /** Where the text comes from: the app's resources, or in a test off the
     *  phone the English file itself (EnglishText). */
    internal interface Source {
        fun text(@StringRes id: Int, args: Array<out Any>): String
        fun counted(@PluralsRes id: Int, n: Int, args: Array<out Any>): String

        /** An Android menu's name as this phone's Settings shows it, or null
         *  for JemRec's own words for it. */
        fun menu(menu: Menu): String?

        /** JemRec's own words [id] for a name on the phone, in the language
         *  the phone is in ([phoneName]). */
        fun phoneName(@StringRes id: Int): String = text(id, emptyArray())

        /** Whether the phone's own language is read from right to left. */
        fun phoneRightToLeft(): Boolean = false

        /** The phone's languages may have changed: asked for again. */
        fun phoneChanged() = Unit

        /** The same in English ([inEnglish]). */
        val english: Source get() = this
    }

    @Volatile
    internal var source: Source? = null

    /** From the first moment of the process (JemRecApp.attachBaseContext). */
    fun from(app: Application) {
        source = AppWords(app)
    }

    /** The phone's languages, or the app's configuration, changed. */
    fun phoneChanged() = source?.phoneChanged()

    private val inEnglish = ThreadLocal<Source>()

    /** [say], read in English whatever JemRec is in: for a report copied for
     *  GitHub that holds a sentence the screen says too. */
    fun inEnglish(say: () -> String): String {
        val before = inEnglish.get()
        inEnglish.set(here().english)
        try {
            return say()
        } finally {
            inEnglish.set(before)
        }
    }

    /** Whether a notification with no letter to go by is laid out from the
     *  right: by the phone's language, whatever JemRec's ([ordered]). Not in
     *  a report's English, which has no marks in it. */
    internal fun phoneRightToLeft(): Boolean = inEnglish.get() == null && here().phoneRightToLeft()

    internal fun here(): Source =
        inEnglish.get() ?: checkNotNull(source) { "No text yet: JemRecApp sets it; a test off the phone takes the EnglishText rule" }

    /** The language the text is in, "en", "uk" or "pt-BR": what the file read says of
     *  itself. Not the phone's first language, which may be one JemRec is
     *  not in. */
    val language: String get() = words(R.string.language)

    /** The same, for writing a number or a date among its words. */
    val locale: Locale get() = Locale.forLanguageTag(language)
}

/** The text [id], its places filled with [args] and Android's menus by name,
 *  each kept in its own order ([whole]). */
fun words(@StringRes id: Int, vararg args: Any): String = ordered(Menu.fill(Words.here().text(id, wholeOnes(args))))

/** The text [id] for [n] things - "1 call", "5 calls" - as the language counts
 *  them. [n] fills the first place unless other [args] are given. */
fun counted(@PluralsRes id: Int, n: Int, vararg args: Any): String =
    ordered(Menu.fill(Words.here().counted(id, n, if (args.isEmpty()) arrayOf(n) else wholeOnes(args))))

private fun wholeOnes(args: Array<out Any>): Array<out Any> =
    if (args.none { it is String }) args else Array(args.size) { i -> args[i].let { if (it is String) whole(it) else it } }

/**
 * The name [id] of a menu, a switch or a button of the phone's that has no
 * label in the Settings app ([Menu] has those that do): a maker's own, or one
 * in a question of Android's. In the language the phone is in, as its screens
 * are, where JemRec is in another: in Ukrainian on the Honor in English, it
 * said «Запуск додатків» of the menu that phone calls "App launch"
 * (2026-12-25).
 */
fun phoneName(@StringRes id: Int): String = Words.here().phoneName(id)

private class AppWords(private val app: Context) : Words.Source {
    private val menus = PhoneMenus(app)

    /** res/values: no translation is named "en". */
    override val english: Words.Source by lazy {
        AppWords(inLanguage(Locale.ENGLISH))
    }

    override fun text(id: Int, args: Array<out Any>): String =
        if (args.isEmpty()) app.resources.getString(id) else app.resources.getString(id, *args)

    /**
     * Android picks the form - "1 call", "5 calls" - by the first language
     * its configuration names, not by that of the text it found
     * (ResourcesImpl.getPluralRule, AOSP 12 to 17). On a phone in a language
     * JemRec is not in, the text is English and was counted as the phone's:
     * "1 calls" in Korean, "21 call" in Russian (1.25's review). So counted
     * from resources whose language is the text's own, made once for it.
     */
    override fun counted(id: Int, n: Int, args: Array<out Any>): String {
        val language = text(R.string.language, emptyArray())
        val there = counting?.takeIf { it.first == language }
            ?: (language to inLanguage(Locale.forLanguageTag(language)).resources).also { counting = it }
        return there.second.getQuantityString(id, n, *args)
    }

    @Volatile
    private var counting: Pair<String, Resources>? = null

    private fun inLanguage(locale: Locale): Context =
        app.createConfigurationContext(Configuration().apply { setLocale(locale) })

    override fun menu(menu: Menu): String? = menus.name(menu)

    /** But in English JemRec's own, as [Menu.shown]. */
    override fun phoneName(id: Int): String =
        if (text(R.string.language, emptyArray()) == "en") text(id, emptyArray()) else menus.own(id)

    override fun phoneRightToLeft(): Boolean = menus.rightToLeft()

    override fun phoneChanged() = menus.phoneChanged()
}

/** [items] as a sentence has them: "a", "a and b", "a, b and c" - with [or],
 *  "a, b or c". Each must be a text that stands by itself. Chinese and
 *  Japanese put a space round "and" beside a Latin name ("Jitsi Meet 和
 *  Zoom") and none beside their own characters. */
fun listed(items: List<String>, or: Boolean = false): String {
    if (items.size < 2) return strung(items)
    return words(if (or) R.string.list_or else R.string.list_and, strung(items.dropLast(1)), items.last())
        .replace(SPACE_AMONG_WIDE, "")
}

/** Chinese and Japanese characters, their marks and Chinese quotes. */
private const val WIDE = "[\\u2E80-\\u9FFF\\uF900-\\uFAFF\\uFF00-\\uFF60\\u201C\\u201D]"
private val SPACE_AMONG_WIDE = Regex("(?<=$WIDE) (?=$WIDE)")

/** One sentence after another, the ones there are, as the language writes them:
 *  English puts a space between, Chinese and Japanese nothing (Android's own
 *  Settings: 0 of 339 and 0 of 386 texts have one after a full stop). */
fun sentences(vararg parts: String?): String =
    parts.filterNotNull().reduceOrNull { a, b -> words(R.string.text_then, a, b) }.orEmpty()

/** What stands between two sentences, or a label and what it says: a space, or
 *  nothing ([sentences]). */
fun gap(): String = words(R.string.text_then, "", "")

/** Parts of one sentence that each say something, one after another: "restored
 *  3, could not do 2". Not a list of things ([strung]): Chinese has another
 *  comma for those. */
fun clauses(vararg parts: String?): String =
    parts.filterNotNull().reduceOrNull { a, b -> words(R.string.clause_then, a, b) }.orEmpty()

/** [text] in capitals, as its own language writes them: Turkish has "İ" for
 *  "i". Kotlin's uppercase() is English's in every language, and made
 *  "Bildirimler" BILDIRIMLER: letters Turkish has, in another word. */
fun capitals(text: String): String = text.uppercase(Words.locale)

/** A messenger's name in capitals. It is of no language: by Turkish's rules
 *  Viber was VİBER in Deck and Multitrack. */
fun capitalsOfName(name: String): String = name.uppercase(Locale.ROOT)

/** [text] with a capital first, for one that begins a line where it was
 *  written to stand inside one ([capitals]). */
fun capitalFirst(text: String): String = text.replaceFirstChar { it.titlecase(Words.locale) }

/** [items] in one line, a dot between: "21 Oct, 16:02 · 4:12". The dot stays
 *  with the words before it: in French and German, whose lines are longer, a
 *  second line began with one (the trash's pictures, 2026-12-26). */
fun dotted(items: List<String>): String = ordered(items.joinToString("\u00A0· ", transform = ::whole))

/** [items] one after another: "a, b, c". */
fun strung(items: List<String>): String =
    items.reduceOrNull { a, b -> words(R.string.list_more, a, b) }.orEmpty()
