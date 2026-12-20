package com.jemcik.jemrec.calls

import android.app.AppOpsManager
import android.content.Context
import android.os.Process
import android.provider.CallLog
import android.util.Log
import com.jemcik.jemrec.answering.EmergencyPause

/**
 * Whether the user knows a caller, for the answering machine's *Numbers not
 * in your contacts* (AnsweringMachine.strangersAtOnce; discussion #104):
 * someone in the contacts, or a number the user has called from this phone -
 * a courier or a clinic rung once is expected to ring back, and is in no
 * contact. The iPhone's Silence Unknown Callers let them through too, up to
 * iOS 18 (support.apple.com/guide/iphone/iphe4b3f7823/18.0/ios/18.0: "recent
 * outgoing calls"), and Silence can be set to (its 88db207).
 *
 * A stranger is answered before the user could have picked up, so whatever
 * cannot be told is never taken for one: a permission missing, a lookup that
 * failed, or a number the network did not pass on is null, and the call rings
 * its usual time.
 */
internal object KnownCallers {

    /** Whether JemRec may read both what tells a stranger: the call log and
     *  the contacts. With an app op set to ignore, as an app-ops tool does,
     *  the permission still reads as granted, and every lookup comes back
     *  empty (AOSP ContentProvider.Transport.query, PERMISSION_SOFT_DENIED):
     *  everybody a stranger. Only that mode: a maker's own, one that asks,
     *  say, is left to the lookup. And only here: the screens go by the
     *  permission, as they can offer nothing better - Android, asked for one
     *  granted already, shows no dialog. */
    fun canTell(context: Context): Boolean =
        CallLogLookup.granted(context) && CallLogLookup.photosGranted(context) &&
            !ignored(context, AppOpsManager.OPSTR_READ_CALL_LOG) && !ignored(context, AppOpsManager.OPSTR_READ_CONTACTS)

    private fun ignored(context: Context, op: String): Boolean =
        context.getSystemService(AppOpsManager::class.java)
            // The name Android 16 took back, as in SelfTest.
            .checkOpNoThrow(op, Process.myUid(), context.packageName) == AppOpsManager.MODE_IGNORED

    /**
     * True for a caller the user knows, false for a stranger, null when it
     * cannot be told. [number] is the call's, null where Telecom gives none:
     * it hands an in-call service a number only where showing it is allowed
     * (AOSP ParcelableCallUtils.toParcelableCall). [hidden]: because the
     * caller withheld it (TelecomManager.PRESENTATION_RESTRICTED), which is a
     * stranger; a number lost on the way - a call from abroad, say - may be
     * anybody's, a contact's too. [telecomName] is the contact's name as
     * Telecom found it for the call screen
     * (Call.Details.getContactDisplayName): it looks in a work profile's
     * contacts too (PhoneLookup.ENTERPRISE_CONTENT_FILTER_URI), which the
     * lookup here does not - read in AOSP 12 and 16, not tried. [cache] is
     * the call's own, so the rules on whose calls to record and this ask the
     * contacts once.
     *
     * The permissions first, a hidden number's call among the rest, though
     * nothing is looked up for it: without them the screen says that nobody
     * is answered at once.
     */
    fun known(
        context: Context,
        number: String?,
        hidden: Boolean,
        telecomName: String?,
        cache: MutableMap<String, CallLogLookup.Contact> = mutableMapOf(),
    ): Boolean? {
        if (!canTell(context)) return null
        if (number.isNullOrBlank()) return if (hidden) false else null
        if (!telecomName.isNullOrBlank()) return true
        // Telecom names no emergency number, and the call log has none of the
        // calls to one (AOSP CallLogManager.okayToLogCall).
        if (EmergencyPause.isEmergencyNumber(context, number)) return true
        val contact = CallLogLookup.contactFor(context, number, cache)
        return when {
            contact.failed -> null
            contact.ids.isNotEmpty() -> true
            else -> called(context, number)
        }
    }

    /**
     * Whether the call log still has a call from this phone to [number]; null
     * when it could not be read. The numbers are compared here, by their last
     * seven digits (PhoneNumbers.sameNumber), so 0501234567 dialled is
     * +380501234567 calling back; and whole, with the country code of the
     * row's country, for those where a whole number has fewer
     * (sameWithCountry). One dialled with a code in front, *67 to hide the
     * user's own number, is compared as it stands. The log's own filter by a
     * number (CALLS_FILTER) misses some from Android 13 on: its provider hands
     * the number over with quote marks inside it, and a short one, 3700, or a
     * Russian one dialled with 8 and calling back with +7, then matches
     * nothing (AOSP CallLogProvider, OldPhoneNumberUtils.cpp; read, not
     * tried). Without the account column, so a call made in an app that logs
     * its calls there - Google Meet's - counts too: the user rang them, and a
     * doubt here rings (CallLogRows drops an app's rows only by that column).
     */
    private fun called(context: Context, number: String): Boolean? = runCatching {
        val dialled = CallLogRows.readOrNull(
            context,
            arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.COUNTRY_ISO),
            "${CallLog.Calls.TYPE} = ?",
            arrayOf(CallLog.Calls.OUTGOING_TYPE.toString()),
            null,
        )?.map { (PhoneNumbers.dialled(it.number) ?: it.number) to it.country }?.distinct()
        dialled?.any { (to, _) -> PhoneNumbers.sameNumber(to, number) }?.let { same ->
            same || dialled.any { (to, country) -> PhoneNumbers.sameWithCountry(to, number, country) }
        }
    }.onFailure { Log.w("JemRec", "calls: could not look for a call to the caller's number", it) }.getOrNull()
}
