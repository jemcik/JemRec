package com.jemcik.jemrec.ui

import android.content.Context
import android.telephony.TelephonyManager
import com.jemcik.jemrec.calls.CallHistory
import com.jemcik.jemrec.calls.CallLogRows
import com.jemcik.jemrec.calls.PhoneNumbers
import com.jemcik.jemrec.calls.VoipApps
import com.jemcik.jemrec.recordings.FileNames
import com.jemcik.jemrec.recordings.Recording
import com.jemcik.jemrec.recordings.appCall
import com.jemcik.jemrec.text.withoutMarks
import java.text.Normalizer
import java.util.Locale

/*
 * Who is the same person, for "All calls with Olivia Bennett" (Details,
 * discussion #194). Kept out of the screens so it is tested off them
 * (OnePersonTest).
 *
 * A row says a name and maybe a number, and not which contact: a phone call's
 * name is looked up by its number, a messenger's is what its notification
 * said, with no number at all. So two rows are one person's by the same name
 * or the same number, and by what those lead to: Olivia's name on two numbers
 * makes a row with either of them hers, and the list is the same from
 * whichever of her calls it is asked. Two contacts with one name are listed
 * together, as their rows look the same already (the user's choice,
 * 2026-12-30); telling them apart would do for phone calls alone.
 */

/**
 * Whom a list is narrowed to, as the row it was asked from says it: [caller]
 * is what the row shows, a name or a number, and what the list's line says.
 * [country] is the phone's own ([phoneCountry]), to read a number without a
 * country's code by - kept with the rest, so the list is the same after
 * JemRec's process ended.
 */
data class Person(val caller: String, val number: String? = null, val country: String? = null) {
    companion object {
        /** The person a row is with; null where it says nobody - a hidden
         *  number and "Viber call" may be anyone, another app's file is no
         *  one's. */
        fun of(caller: String?, number: String?, country: String?): Person? =
            caller?.takeIf { wordsForNobody(it) == null }?.let { Person(it, number, country) }
    }
}

/** The country a number dialled here has when it names none: the SIM's, which
 *  abroad stays the one its owner dials by, else the network's. Neither needs
 *  a permission. */
internal fun phoneCountry(context: Context): String? {
    val telephony = context.getSystemService(TelephonyManager::class.java) ?: return null
    return telephony.simCountryIso?.takeIf { it.isNotBlank() } ?: telephony.networkCountryIso?.takeIf { it.isNotBlank() }
}

/** The words JemRec itself writes for a caller nobody named - "Unknown
 *  number", "Viber call" - that [caller] is, in the language of now; null for
 *  a name or a number. */
internal fun wordsForNobody(caller: String): (() -> String)? {
    val own = listOf<() -> String>({ CallLogRows.UNKNOWN }) +
        VoipApps.KNOWN.map { it.label }.distinct().map { app -> { appCall(app) } } + { appCall(VoipApps.otherLabel) }
    return own.firstOrNull { it() == caller }
}

/** Whether "All calls with [person]" would change the list: they have more
 *  than the one row there, and it is not all theirs - the chips' own rule
 *  (chipsFor). */
internal fun <T> worthNarrowing(rows: List<T>, person: Person, party: (T) -> Pair<String?, String?>): Boolean =
    rowsWith(rows, person, party).size in 2 until rows.size

internal fun recordingsWith(recordings: List<Recording>, person: Person): List<Recording> = rowsWith(recordings, person) { it.party() }

internal fun callsWith(calls: List<CallHistory.Call>, person: Person): List<CallHistory.Call> = rowsWith(calls, person) { it.party() }

/** A row's caller, as it shows them, and number. */
internal fun Recording.party(): Pair<String?, String?> = caller to number

internal fun CallHistory.Call.party(): Pair<String?, String?> = label to number

/**
 * The rows with [person], in their order; [party] is a row's caller and
 * number. Every name one of their numbers has and every number one of their
 * names has are theirs too, until there are no more.
 */
internal fun <T> rowsWith(rows: List<T>, person: Person, party: (T) -> Pair<String?, String?>): List<T> {
    // A person's rows say the same over and over: each pair is read once.
    val read = HashMap<Pair<String?, String?>, Who>()
    val who = rows.map { row -> party(row).let { read.getOrPut(it) { whoIs(it.first, it.second, person.country) } } }
    val asked = whoIs(person.caller, person.number, person.country)
    val names = hashSetOf<String>()
    val numbers = hashSetOf<String>()
    fun take(one: Who): Boolean = (one.name?.let(names::add) == true) or (one.number?.let(numbers::add) == true)
    take(asked)
    val others = who.toMutableSet()
    do {
        val found = others.filter { one ->
            one.name in names || one.number != null && numbers.any { sameNumber(one.number, it, person.country) }
        }
        others -= found.toSet()
    } while (found.map(::take).any { it })
    return rows.filterIndexed { i, _ -> who[i].let { it.name in names || it.number in numbers } }
}

/** A row's caller as two are compared: the [name] with a letter's case, a
 *  file's name's limits and an accent's two spellings aside, the [number] as
 *  its digits. */
private data class Who(val name: String?, val number: String?)

private fun whoIs(caller: String?, number: String?, country: String?): Who {
    // A caller that is only a number is no name: the one the call log gave,
    // or - named by number, or a messenger's caller nobody saved - all there
    // is of it. But beside another number it is one: a contact saved as "477".
    val digits = (number ?: caller?.takeIf(::onlyANumber))?.let(::digitsOf)
    val name = caller?.takeUnless { onlyANumber(it) && sameNumber(digitsOf(it), digits, country) }
    return Who(name?.let(::nameKey), digits)
}

/** As a file's name keeps it (FileNames.clean), since that is all an older
 *  recording has: "A/B Plumbing" is "A B Plumbing" there. */
private fun nameKey(name: String): String? =
    Normalizer.normalize(name.withoutMarks(), Normalizer.Form.NFC).let { FileNames.clean(it) ?: it.trim() }
        .lowercase(Locale.ROOT).ifEmpty { null }

/** A number's digits with a leading +, less what is dialled before and after
 *  it (PhoneNumbers.dialled); a code, *86, or an address as it stands. */
private fun digitsOf(number: String): String =
    number.takeIf { n -> n.none { it.isLetter() } }?.let { PhoneNumbers.digits(PhoneNumbers.dialled(it)) } ?: number.trim()

/**
 * Whether two numbers are one: digit for digit, or with their country's codes
 * (Android's own library). Not by their last seven digits, as the app matches
 * a call to its row in the log (PhoneNumbers.sameNumber): 0501234567 is
 * +380671234567 by those as much as +380501234567, and by it two people with
 * such numbers were one (tried 2026-12-30).
 */
private fun sameNumber(a: String, b: String?, country: String?): Boolean = a == b || PhoneNumbers.sameWithCountry(a, b, country)

/** Whether [text] is a number and nothing else, however it is spaced. */
internal fun onlyANumber(text: String): Boolean = text.withoutMarks().let { plain -> plain.any { it.isDigit() } && plain.all { it.isDigit() || it in NUMBER_MARKS } }

/** What is written between a number's digits, and before them. */
private const val NUMBER_MARKS = "+-().,;/#* \u00A0\u2010\u2011\u2013"
