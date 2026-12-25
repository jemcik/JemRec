package com.jemcik.jemrec.calls

import android.content.Context
import android.database.Cursor
import android.provider.CallLog
import com.jemcik.jemrec.R
import com.jemcik.jemrec.text.words

/**
 * The phone's call log, row by row, for every query JemRec makes of it: each
 * asks with its own columns, selection and order, and the rows come back read
 * one way - phone calls only (CallLogLookup.isPhoneCall), a blank name,
 * number or country as none.
 */
internal object CallLogRows {

    /** What a person sees for a call with neither a name nor a number: a
     *  withheld number is still worth saying so. */
    val UNKNOWN: String get() = words(R.string.calls_unknown_number)

    /**
     * A call the answering machine took and the user never did, as the
     * recorder leaves it (MissedMark, 1.16): MISSED, with the seconds it
     * lasted. Telecom writes every missed call it logs with 0 s - a missed
     * call "has no age" (AOSP Call.getAgeMillis; CallLogManager logs that age
     * as the duration) - so the duration is what tells the two apart. The
     * call went off-hook all the same, and every reader takes it as the
     * answered incoming call it was before the mark: named, matched to its
     * recording, counted. A caller gone within the first second leaves 0 s,
     * and reads as a plain missed call. Needs DURATION among the columns.
     */
    fun answeredByMachine(type: Int, seconds: Int): Boolean =
        type == CallLog.Calls.MISSED_TYPE && seconds > 0

    /** The machine's rows (answeredByMachine), as a condition for a
     *  selection. */
    const val MACHINE_ANSWERED: String =
        "(${CallLog.Calls.TYPE} = ${CallLog.Calls.MISSED_TYPE} AND ${CallLog.Calls.DURATION} > 0)"

    /** The rows of calls that went off-hook here - an answered incoming
     *  call, an outgoing one, and the machine's - as a condition. */
    const val OFF_HOOK: String = "(${CallLog.Calls.TYPE} IN (${CallLog.Calls.INCOMING_TYPE}, " +
        "${CallLog.Calls.OUTGOING_TYPE}) OR $MACHINE_ANSWERED)"

    /** One row. A column the query did not ask for reads as 0 or none.
     *  [logged]: when the row was last written (LAST_MODIFIED) - Android's
     *  provider stamps it at every insert and update (AOSP ContactsProvider,
     *  DbModifierWithNotification, android12-release and main), and
     *  Telecom inserts a call's row as the call ends (CallLogManager); 0
     *  where the provider leaves it so. */
    data class Row(
        val at: Long,
        val seconds: Int,
        val type: Int,
        val number: String?,
        val name: String?,
        val country: String?,
        val logged: Long = 0L,
    ) {
        /** An incoming call answered: INCOMING, or the machine's
         *  (answeredByMachine). */
        val incoming: Boolean get() = type == CallLog.Calls.INCOMING_TYPE || answeredByMachine(type, seconds)

        /** A name is what a person recognises; the number is the fallback. */
        val label: String get() = name ?: number ?: UNKNOWN
    }

    /** The phone calls among the rows [selection] picks, in [order]. Throws
     *  as the provider does; no cursor is no rows. */
    fun read(
        context: Context,
        columns: Array<String>,
        selection: String?,
        args: Array<String>?,
        order: String?,
    ): List<Row> = readOrNull(context, columns, selection, args, order).orEmpty()

    /** [read], and null with no cursor, the provider not answering - for
     *  KnownCallers, which must not take that for a number never called. */
    fun readOrNull(
        context: Context,
        columns: Array<String>,
        selection: String?,
        args: Array<String>?,
        order: String?,
    ): List<Row>? = context.contentResolver.query(CallLog.Calls.CONTENT_URI, columns, selection, args, order)?.use { cursor ->
        val out = mutableListOf<Row>()
        // A column asked for and not there is the provider's failure.
        fun column(name: String) = if (name in columns) cursor.getColumnIndexOrThrow(name) else -1
        val date = column(CallLog.Calls.DATE)
        val duration = column(CallLog.Calls.DURATION)
        val type = column(CallLog.Calls.TYPE)
        val number = column(CallLog.Calls.NUMBER)
        val name = column(CallLog.Calls.CACHED_NAME)
        val account = column(CallLog.Calls.PHONE_ACCOUNT_COMPONENT_NAME)
        val country = column(CallLog.Calls.COUNTRY_ISO)
        val logged = column(CallLog.Calls.LAST_MODIFIED)
        while (cursor.moveToNext()) {
            if (!CallLogLookup.isPhoneCall(cursor.text(account))) continue
            out += Row(
                at = if (date < 0) 0L else cursor.getLong(date),
                seconds = if (duration < 0) 0 else cursor.getInt(duration),
                type = if (type < 0) 0 else cursor.getInt(type),
                number = cursor.text(number)?.takeIf { it.isNotBlank() },
                name = cursor.text(name)?.takeIf { it.isNotBlank() },
                country = cursor.text(country)?.takeIf { it.isNotBlank() },
                logged = if (logged < 0) 0L else cursor.getLong(logged),
            )
        }
        out
    }

    private fun Cursor.text(column: Int): String? = if (column < 0) null else getString(column)
}
