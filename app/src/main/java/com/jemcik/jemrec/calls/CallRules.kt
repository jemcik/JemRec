package com.jemcik.jemrec.calls

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import android.util.Log
import androidx.core.content.edit
import androidx.core.net.toUri
import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.R
import com.jemcik.jemrec.text.Words
import com.jemcik.jemrec.text.words
import java.text.Collator

/**
 * Whose calls to record: all of them unless the user narrows it down. "Whose
 * calls to keep" until 1.17.1: a mark on a recording is to keep it from
 * auto-delete, and this was taken for the same (issue #186).
 *
 * Two questions, asked separately because they are separate: which of your
 * CONTACTS ([Contacts]: all, all but some, only some, none), and whether
 * calls with OTHER numbers - not in your contacts, or hidden - are kept.
 * Between them they cover "everyone", "only my contacts", "only strangers",
 * "only these people" and "everyone but these people".
 *
 * AS THE CALL COMES UP WHERE TELECOM SAYS, AFTER IT OTHERWISE
 *
 * With exact call tracking (CallTracker, on by default), Telecom tells this
 * app the number as the call comes up, and a call these rules leave out is
 * skipped there: the recorder is told before it records, or within its first
 * seconds. Without it, nothing on the phone tells this app who a call is with
 * while it lasts: the call-state callback gives no number, by design, and the
 * call log has it only once the call has ended. So then every call is
 * recorded, and when it ends RecordingSaver asks the log who it was before
 * saving: a call these rules leave out is deleted from the daemon there and
 * then, and never reaches the recordings folder. The saver asks the rules
 * again either way.
 *
 * KEPT WHEN UNSURE. A call the log does not have, or a phone that no longer
 * lets JemRec read the log, keeps its recording - a recording can be deleted
 * later, a lost one cannot be made again. And a call the user tapped Record
 * on in ask-first mode is kept whatever the rules say: they asked for it.
 *
 * The chosen contacts are stored as the contacts provider's lookup links,
 * which survive a contact being edited, synced or merged; a contact deleted
 * since simply drops out of the list.
 */
object CallRules {

    private const val TAG = "JemRec"

    enum class Contacts { ALL, ALL_BUT, ONLY, NONE }

    private const val KEY_CONTACTS = "rules_contacts"
    private const val KEY_CHOSEN = "rules_chosen"
    private const val KEY_OTHERS = "rules_other_numbers"

    fun contacts(context: Context): Contacts =
        runCatching { Contacts.valueOf(Prefs.of(context).getString(KEY_CONTACTS, null)!!) }
            .getOrDefault(Contacts.ALL)

    fun setContacts(context: Context, contacts: Contacts) {
        Prefs.of(context).edit { putString(KEY_CONTACTS, contacts.name) }
    }

    /** Calls with numbers not in the contacts, and hidden ones. */
    fun otherNumbers(context: Context): Boolean = Prefs.of(context).getBoolean(KEY_OTHERS, true)

    fun setOtherNumbers(context: Context, on: Boolean) {
        Prefs.of(context).edit { putBoolean(KEY_OTHERS, on) }
    }

    /** Whether anything is left out at all. With nothing, a call is saved
     *  without asking the call log first, exactly as before these existed. */
    fun active(context: Context): Boolean = contacts(context) != Contacts.ALL || !otherNumbers(context)

    /** How many calls rules so set let through. */
    internal enum class Lets { ALL, SOME, NONE }

    /** What rules so set come to, with [chosen] contacts in their list: "all
     *  but" nobody lets all through, "only" nobody no contact. For what
     *  Settings and Copy a report say of them. Pure; held to [keeps] by
     *  CallRulesContactsTest. */
    internal fun lets(contacts: Contacts, otherNumbers: Boolean, chosen: Int): Lets {
        val everyContact = contacts == Contacts.ALL || (contacts == Contacts.ALL_BUT && chosen == 0)
        val noContact = contacts == Contacts.NONE || (contacts == Contacts.ONLY && chosen == 0)
        return when {
            everyContact && otherNumbers -> Lets.ALL
            noContact && !otherNumbers -> Lets.NONE
            else -> Lets.SOME
        }
    }

    /**
     * Whose calls to record, for [number], while its call rings or is dialled
     * (CallTracker): true if kept - or no rules - false if left out, null
     * when it cannot be told: no call log or contacts, or the lookup failed.
     * [cache] is the call's own, for what else asks who it is (KnownCallers).
     */
    internal fun verdict(
        context: Context,
        number: String?,
        cache: MutableMap<String, CallLogLookup.Contact> = mutableMapOf(),
    ): Boolean? = when {
        !active(context) -> true
        !CallLogLookup.granted(context) || !CallLogLookup.photosGranted(context) -> null
        else -> CallLogLookup.contactFor(context, number, cache)
            .let { if (it.failed) null else keeps(context, it.ids) }
    }

    /**
     * Whether the rules get a say in a recording that began at [startMillis],
     * when it is saved. Not when it was recorded because the user tapped
     * Record - ask-first mode at the time, or phone calls switched off since
     * its question came up - since no rule overrides asking for it. And not
     * without the contacts, which say who is who: the rules stand down rather
     * than take every contact for a stranger.
     */
    fun applies(context: Context, startMillis: Long): Boolean {
        if (!active(context)) return false
        if (!CallLogLookup.photosGranted(context)) return false
        val state = CoverageHistory.stateAt(CoverageHistory.read(context), startMillis)
            ?: CoverageHistory.current(context)
        return state != CoverageHistory.State.ASK_FIRST && state != CoverageHistory.State.PHONE_CALLS_OFF
    }

    /**
     * Whether a call with the contact [contactId] is kept - null meaning the
     * number is not in the contacts, or there was no number. Pure.
     */
    internal fun keeps(contacts: Contacts, otherNumbers: Boolean, contactId: Long?, chosen: Set<Long>): Boolean =
        when {
            contactId == null -> otherNumbers
            contacts == Contacts.ALL -> true
            contacts == Contacts.ALL_BUT -> contactId !in chosen
            contacts == Contacts.ONLY -> contactId in chosen
            else -> false
        }

    /**
     * Whether a call with a number belonging to [contactIds] is kept - none
     * meaning a number in no contact, or no number. With several (a shared
     * landline, one person saved twice), kept if any of them is. [chosen]
     * null is the chosen contacts that could not be read: kept, rather than
     * a contact's call left out on a failed lookup. Pure.
     */
    internal fun keeps(contacts: Contacts, otherNumbers: Boolean, contactIds: List<Long>, chosen: Set<Long>?): Boolean =
        when {
            contactIds.isEmpty() -> otherNumbers
            contacts == Contacts.ALL -> true
            contacts == Contacts.NONE -> false
            chosen == null -> true
            else -> contactIds.any { keeps(contacts, otherNumbers, it, chosen) }
        }

    fun keeps(context: Context, contactIds: List<Long>): Boolean {
        val contacts = contacts(context)
        // The chosen ones are only asked for when they matter.
        val chosen = if (contacts == Contacts.ALL_BUT || contacts == Contacts.ONLY) chosenIds(context) else emptySet()
        return keeps(contacts, otherNumbers(context), contactIds, chosen)
    }

    // --- the chosen contacts -----------------------------------------------------

    /** One chosen contact, as Settings lists it. */
    data class Chosen(val key: String, val name: String, val photo: Uri?)

    private fun chosenKeys(context: Context): Set<String> =
        Prefs.of(context).getStringSet(KEY_CHOSEN, emptySet())?.toSet() ?: emptySet()

    /** Add the contact the picker returned. Whether it was added. */
    @Synchronized
    fun add(context: Context, contact: Uri): Boolean {
        val lookup = runCatching {
            ContactsContract.Contacts.getLookupUri(context.contentResolver, contact)
        }.onFailure { Log.w(TAG, "rules: could not read the picked contact", it) }.getOrNull() ?: return false
        Prefs.of(context).edit { putStringSet(KEY_CHOSEN, chosenKeys(context) + lookup.toString()) }
        return true
    }

    @Synchronized
    fun remove(context: Context, key: String) {
        Prefs.of(context).edit { putStringSet(KEY_CHOSEN, chosenKeys(context) - key) }
    }

    /** The chosen contacts that still exist, by name. Blocking. */
    fun chosen(context: Context): List<Chosen> = chosenKeys(context).mapNotNull { key ->
        runCatching {
            val contact = ContactsContract.Contacts.lookupContact(context.contentResolver, key.toUri())
                ?: return@runCatching null
            context.contentResolver.query(
                contact,
                arrayOf(ContactsContract.Contacts.DISPLAY_NAME, ContactsContract.Contacts.PHOTO_THUMBNAIL_URI),
                null, null, null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                Chosen(
                    key = key,
                    name = cursor.getString(0)?.takeIf { it.isNotBlank() } ?: words(R.string.calls_unnamed_contact),
                    photo = cursor.getString(1)?.takeIf { it.isNotBlank() }?.toUri(),
                )
            }
        }.getOrNull()
    }.sortedWith(compareBy(Collator.getInstance(Words.locale)) { it.name })

    /** The chosen contacts' ids as the provider numbers them now: a merge or
     *  a re-sync can change an id, and the lookup link follows it. A contact
     *  since deleted is simply gone; but a lookup that FAILED makes the whole
     *  set unknown (null) - dropping that contact would leave their calls
     *  out in "only these people". */
    private fun chosenIds(context: Context): Set<Long>? {
        val ids = mutableSetOf<Long>()
        for (key in chosenKeys(context)) {
            val id = runCatching {
                ContactsContract.Contacts.lookupContact(context.contentResolver, key.toUri())
                    ?.let(ContentUris::parseId)
            }.getOrElse { return null }
            if (id != null) ids += id
        }
        return ids
    }
}
