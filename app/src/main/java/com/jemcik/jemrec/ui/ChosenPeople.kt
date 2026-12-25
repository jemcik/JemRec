package com.jemcik.jemrec.ui

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Contacts
import android.telephony.PhoneNumberUtils
import android.util.Log
import androidx.core.net.toUri
import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.R
import com.jemcik.jemrec.calls.CallLogLookup
import com.jemcik.jemrec.text.words

/**
 * The people chosen under Whose calls to record, on their way to another
 * phone. CallRules keeps links into this phone's contacts, which another may
 * not know: a link for a contact of no account is looked up there by an
 * internal number, and can come to someone else (AOSP's ContactsProvider,
 * read 2026-12-22). So the file has their phone numbers, as CallVault's
 * does, and each is looked for among the contacts of the phone it is opened
 * on, by Android's own matching (CallLogLookup.contactFor) - the same that
 * says who a call is with.
 */
internal object ChosenPeople {

    private const val TAG = "JemRec"

    /** A contact found here. */
    data class Person(val id: Long, val name: String)

    /** Who of the file's people is here: [found], each once, and [missing],
     *  a number of each who is not. [apart]: by the contact's id, the numbers
     *  the file has for someone found that no contact found has. */
    data class Found(val found: List<Person>, val missing: List<String>, val apart: Map<Long, List<String>>)

    /**
     * Each chosen person's numbers, with the country code where the phone
     * knows it; null if the contacts cannot be read, or not all of them: a
     * list short of someone would leave their calls out on the other phone
     * without a word. One with no number is left out - no call is ever from
     * them. Blocking.
     */
    fun numbers(context: Context): List<List<String>>? {
        if (links(context).isEmpty()) return emptyList()
        if (!CallLogLookup.photosGranted(context)) return null
        return runCatching { chosen(context).map { numbersOf(context.contentResolver, it.id) } }
            .onFailure { Log.w(TAG, "settings file: could not read the chosen contacts' numbers", it) }
            .getOrNull()?.filter { it.isNotEmpty() }
    }

    private fun numbersOf(contacts: ContentResolver, id: Long): List<String> {
        val cursor = contacts.query(
            Phone.CONTENT_URI, arrayOf(Phone.NORMALIZED_NUMBER, Phone.NUMBER), "${Phone.CONTACT_ID} = ?", arrayOf("$id"), null,
        )
        return checkNotNull(cursor) { "no answer from the contacts" }.use {
            buildList {
                while (it.moveToNext()) {
                    // A short number has no form with a country code; what
                    // follows a pause is an extension, not the number.
                    val number = it.getString(0)?.takeIf(String::isNotBlank)
                        // Caller ID hidden or shown for one call is dialled in
                        // front of a number, as PhoneNumbers.dialled has it.
                        ?: PhoneNumberUtils.extractNetworkPortion(it.getString(1))?.removePrefix("#31#")?.removePrefix("*31#")
                    if (number != null && SettingsFile.isNumber(number)) add(number)
                }
            }.distinct().take(SettingsFile.MOST_NUMBERS)
        }
    }

    /**
     * The people chosen on this phone, each once: two contacts chosen may be
     * one since, with two links to it. One whose contact is deleted since is
     * in no list of theirs either. Throws when the contacts do not answer.
     * Read here and not with CallRules.chosen, which is for a list on the
     * screen and passes over whom it cannot read: saved so, the file was
     * short of them and said nothing (this file's own test, 2026-12-22).
     */
    private fun chosen(context: Context): Set<Person> = buildSet {
        for (link in links(context)) {
            val cursor = context.contentResolver.query(link.toUri(), arrayOf(Contacts._ID, Contacts.DISPLAY_NAME), null, null, null)
            checkNotNull(cursor) { "no answer from the contacts" }.use {
                if (it.moveToFirst()) add(Person(it.getLong(0), name(it.getString(1))))
            }
        }
    }

    /** CallRules' links to those chosen here. */
    fun links(context: Context): Set<String> = Prefs.of(context).getStringSet(SettingsFile.PEOPLE, null).orEmpty()

    /** How many are chosen here, the contacts allowed or not. Blocking. */
    fun count(context: Context): Int = (if (CallLogLookup.photosGranted(context)) here(context)?.size else null) ?: links(context).size

    private fun name(inContacts: String?): String = inContacts?.takeIf(String::isNotBlank) ?: words(R.string.calls_unnamed_contact)

    /** [people] looked for here ([match]); null if the contacts did not
     *  answer. Blocking. */
    fun find(context: Context, people: List<List<String>>): Found? {
        if (!CallLogLookup.photosGranted(context)) return null
        val cache = mutableMapOf<String, CallLogLookup.Contact>()
        val having = people.flatten().distinct().associateWith { number ->
            CallLogLookup.contactFor(context, number, cache).also { if (it.failed) return null }.ids
        }
        val match = match(people, having)
        val ids = match.contacts.filterNotNull()
        val apart = people.zip(match.contacts).mapNotNull { (numbers, id) ->
            id?.let { it to numbers.filter { number -> having.getValue(number).none(ids::contains) } }
        }.toMap().filterValues { it.isNotEmpty() }
        return Found(ids.map { id -> Person(id, nameOf(context.contentResolver, id) ?: return null) }, match.missing, apart)
    }

    /** For each of a file's people the contact they are here, or null; and a
     *  number of each who is [missing]. */
    internal class Match(val contacts: List<Long?>, val missing: List<String>)

    /**
     * Who of the file is which contact here, [having] saying which contacts
     * have each number. Everyone comes out in one of three ways, so that
     * nobody goes without a word:
     *
     * - as a contact of their own, nobody else's in the file;
     * - missing, by a number of theirs that no contact here has;
     * - with each of their numbers in a contact found for someone else: two
     *   in the file who are one here.
     *
     * Theirs is the contact with the most of their numbers: a landline two
     * people share does not bring in the other. Where some tie, someone
     * placed before moves over for one who could be nobody else (Kuhn's
     * matching). Nobody once placed is put out again, so those with the most
     * numbers here go first: with only Mum in the contacts, Dad of the same
     * landline is the one missing, whichever of them the file has first. Pure.
     *
     * One rule for all of them, after three patches for one case each let the
     * next through (1.23's reviews, 2026-12-22): two of one number came back
     * as one, one took the only contact another had, and Dad above was lost.
     */
    internal fun match(people: List<List<String>>, having: Map<String, List<Long>>): Match {
        fun of(number: String) = having[number].orEmpty()
        val shared = people.map { numbers -> numbers.flatMap(::of).groupingBy { it }.eachCount() }
        val most = shared.map { it.values.maxOrNull() ?: 0 }
        val who = mutableMapOf<Long, Int>()

        fun place(person: Int, tried: MutableSet<Long>): Boolean =
            shared[person].filterValues { it == most[person] }.keys.sortedBy { it in who }.any { id ->
                if (!tried.add(id)) return@any false
                val before = who[id]
                (before == null || place(before, tried)).also { if (it) who[id] = person }
            }
        people.indices.sortedWith(compareByDescending<Int> { most[it] }.thenBy { people[it].size }).forEach { place(it, mutableSetOf()) }

        val missing = mutableListOf<String>()
        for (person in people.indices - who.values.toSet()) {
            // The contact with the most of their numbers is someone else's.
            // Another with one that nobody found has is them; else a number
            // that nobody here has says they are missing.
            val own = people[person].map(::of).firstOrNull { ids -> ids.isNotEmpty() && ids.none { it in who } }
            if (own != null) {
                who[own.first()] = person
            } else {
                people[person].firstOrNull { of(it).isEmpty() }?.let { missing += it }
            }
        }
        val contact = who.entries.associate { it.value to it.key }
        return Match(people.indices.map(contact::get), missing)
    }

    /** Null if the contacts did not answer. */
    private fun nameOf(contacts: ContentResolver, id: Long): String? = runCatching {
        contacts.query(ContentUris.withAppendedId(Contacts.CONTENT_URI, id), arrayOf(Contacts.DISPLAY_NAME), null, null, null)?.use {
            name(if (it.moveToFirst()) it.getString(0) else null)
        }
    }.getOrNull()

    /** The people chosen here now; null if the contacts did not answer. Blocking. */
    fun here(context: Context): Set<Person>? = runCatching { chosen(context) }
        .onFailure { Log.w(TAG, "settings file: could not read who is chosen here", it) }.getOrNull()

    /** CallRules' links to [people]; null if one of them has none: the
     *  contacts stopped answering, or that contact is gone since. Blocking. */
    fun linksTo(context: Context, people: List<Person>): Set<String>? = people.map { person ->
        runCatching { Contacts.getLookupUri(context.contentResolver, ContentUris.withAppendedId(Contacts.CONTENT_URI, person.id)) }
            .onFailure { Log.w(TAG, "settings file: could not read a contact found here", it) }
            .getOrNull()?.toString() ?: return null
    }.toSet()
}
