package com.jemcik.jemrec.recordings

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.jemcik.jemrec.Prefs
import java.util.Locale

/**
 * Auto-delete: recordings older than so many days, and calls too short to
 * have been a conversation. Both off until the user turns them on.
 *
 * NOTHING HERE DELETES. Everything it removes goes to Recently deleted (see
 * Trash) and waits there 30 days, because this runs while nobody is looking,
 * and a rule set to 30 days by someone who meant 90 should cost a restore,
 * not a call. Recordings marked to keep (RecordingMarks) are never touched.
 *
 * Two moments:
 *   - a short call is caught as it is saved ([dropIfTooShort]), before its
 *     after-call notification - nobody wants "Recorded, 3 s" for a wrong number;
 *   - age, and short calls from before the rule was on, in a pass at most once
 *     a day from the keep-alive job ([runIfDue]), and at once when a setting
 *     changes ([run]). The same pass empties what has expired from the trash
 *     in the places Android does not do it itself.
 */
object Retention {

    private const val TAG = "JemRec"
    private const val KEY_MAX_AGE_DAYS = "auto_delete_after_days"
    private const val KEY_MIN_SECONDS = "auto_delete_shorter_than"
    private const val KEY_LAST_RUN = "auto_delete_last_run"
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** The choices the settings offer; 0 is off. */
    val AGE_CHOICES = listOf(0, 30, 90, 180, 365)
    val SHORT_CHOICES = listOf(0, 5, 10, 30)

    fun maxAgeDays(context: Context): Int = Prefs.of(context).getInt(KEY_MAX_AGE_DAYS, 0)

    fun minSeconds(context: Context): Int = Prefs.of(context).getInt(KEY_MIN_SECONDS, 0)

    fun setMaxAgeDays(context: Context, days: Int) = save(context, KEY_MAX_AGE_DAYS, days)

    fun setMinSeconds(context: Context, seconds: Int) = save(context, KEY_MIN_SECONDS, seconds)

    private fun save(context: Context, key: String, value: Int) {
        // A changed rule is applied now, not at the next daily pass.
        Prefs.of(context).edit {
            putInt(key, value)
            putLong(KEY_LAST_RUN, 0L)
        }
    }

    /**
     * Which of these the rules remove. Pure, for the tests.
     *
     * A recording whose date or length cannot be read is left alone: a rule
     * that guessed would be deleting on a guess.
     */
    internal fun select(
        recordings: List<Recording>,
        now: Long,
        maxAgeDays: Int,
        minSeconds: Int,
    ): List<Recording> = recordings.filter { r ->
        if (r.kept) return@filter false
        // JemRec's own recordings only. The chosen folder can be a shared
        // one - Download, Music - and a ringtone or a voice note there is
        // short too; its name is not a recording's, so it is left alone.
        // Until 1.29 a name that began with a date and time, as other
        // recorders' do ("20261021_160200.ogg"), was taken for one of ours.
        if (r.parsedName?.ours != true) return@filter false
        val old = maxAgeDays > 0 &&
            r.startedAtMillis?.let { now - it > maxAgeDays * DAY_MS } == true
        // Not a message, nor one of a call's parts - see dropIfTooShort.
        val short = !r.message && !r.part && minSeconds > 0 && r.durationMillis in 1 until minSeconds * 1000L
        old || short
    }

    /** From the keep-alive job: the pass, if a day has gone by since the
     *  last - which waits with the job for a network where it asks for one
     *  (RecorderKeepAlive.constraints), and under the Battery setting
     *  Restricted for JemRec to be opened. */
    fun runIfDue(context: Context) {
        val last = Prefs.of(context).getLong(KEY_LAST_RUN, 0L)
        if (System.currentTimeMillis() - last < DAY_MS) return
        run(context)
    }

    /**
     * The pass: expired trash out, then the rules.
     *
     * Recordings Android will not let this app trash without the user's yes -
     * typically ones made before a reinstall - come back as one request in
     * [BulkDeleteResult.needsConsent]. The keep-alive job, with nobody to ask,
     * drops it and tries again tomorrow; the settings screen, where the user
     * has just changed a rule, puts it in front of them.
     */
    fun run(context: Context): BulkDeleteResult {
        // The debug build's invented recordings are not files.
        if (Recordings.override != null) return BulkDeleteResult(0, 0, null)
        val now = System.currentTimeMillis()
        Prefs.of(context).edit { putLong(KEY_LAST_RUN, now) }
        // One listing for the purge and the rules: nothing the purge takes
        // was in the list, and a chosen folder was asked twice.
        val scan = RecordingLibrary.scan(context)
        Trash.purgeExpired(context, now, scan)

        val maxAge = maxAgeDays(context)
        val minSeconds = minSeconds(context)
        if (maxAge == 0 && minSeconds == 0) return BulkDeleteResult(0, 0, null)
        val doomed = select(RecordingLibrary.list(context, scan, withCallers = false), now, maxAge, minSeconds)
        if (doomed.isEmpty()) return BulkDeleteResult(0, 0, null)
        val result = Trash.trashAll(context, doomed)
        // An open list has these on screen still; it reads the disk again.
        if (result.deleted > 0) RecordingLibrary.announce("retention")
        Log.i(
            TAG,
            "retention: ${doomed.size} due (older than $maxAge days / under ${minSeconds}s): " +
                "moved ${result.deleted}, failed ${result.failed}, " +
                "${if (result.needsConsent != null) "some need the user's yes" else "none need asking"}",
        )
        return result
    }

    /**
     * A call just saved that is shorter than the rule allows goes straight to
     * the trash, and the caller announces nothing. True if it did. Never a
     * message: "call me back" takes three seconds, and the silence before it
     * is cut already - short is what a good message is.
     *
     * After the save has noted it in the call ledger, so the missed-call check
     * still counts it as recorded: it was, and the user's rule removed it.
     */
    fun dropIfTooShort(context: Context, saved: RecordingSaver.Outcome.Saved): Boolean {
        val min = minSeconds(context)
        // Nor one of a call's recordings, a recorder lost mid-call having
        // left more: the call is not short (RecordingMarks.Parts).
        if (saved.message || saved.part || min == 0 || saved.seconds <= 0 || saved.seconds >= min) return false
        val result = Trash.trash(context, saved.uri, saved.filePath, saved.name)
        Log.i(TAG, "retention: ${FileNames.forLog(saved.name)} is %.1fs, under ${min}s -> ${result.said}".format(Locale.US, saved.seconds))
        if (result !is DeleteResult.Deleted) return false
        // The list refreshed when the save was announced, a moment ago, and
        // showed it; this has it look again.
        RecordingLibrary.announce(saved.name)
        return true
    }
}
