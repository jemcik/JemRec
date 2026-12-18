package com.jemcik.jemrec.recordings

import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.util.Log
import com.jemcik.jemrec.calls.AfterCall
import com.jemcik.jemrec.calls.CallLedger

/**
 * Recently deleted: where a deleted recording waits for [DAYS] days before it
 * is gone for good, and where it can be restored from until then.
 *
 * A call recording is the one thing in this app that cannot be made again, and
 * delete used to be immediate and final - from the list, from the after-call
 * notification, and soon from auto-delete, which deletes things nobody is
 * looking at. So delete now means "move to the trash", and only time empties
 * it.
 *
 * THE THREE PLACES A RECORDING CAN LIVE TRASH DIFFERENTLY, and none of the
 * ways generalises:
 *
 *   - The phone's Recordings folder, through MediaStore (the default): Android
 *     has a trash of its own (IS_TRASHED, Android 11+). The file disappears
 *     from every other app at once, shows in the Files app's trash, and
 *     Android itself removes it when DATE_EXPIRES passes - 30 days - with no
 *     help from JemRec. An app may trash and restore what it owns without
 *     asking. Anything it does not own - a file from before a reinstall -
 *     needs the user's yes in a system dialog, as delete always did.
 *   - A folder the user picked: no trash exists there, so the file is renamed
 *     to the name Android's own trash uses on disk, ".trashed-<expiry>-<name>".
 *     The leading dot hides it from most file managers, the expiry is in the
 *     name, and JemRec deletes it once that passes (see [purgeExpired]).
 *     Android 17 added a trash to folders, and its folder provider now
 *     reports such a name stripped ([inFolder]). Its own trashDocument is no
 *     use here: it moves the file out of the folder, to /sdcard/.trash-storage,
 *     and restoring it from there was refused to JemRec's grant on the folder,
 *     "not a descendant" (the Android 17 emulator, 2026-10-26). The rename
 *     still trashes and restores there, on the emulator and the Honor.
 *   - App storage, for recordings from before the Recordings folder was the
 *     default: the same rename, on the file.
 */
object Trash {

    private const val TAG = "JemRec"

    /** How long a deleted recording waits. Android's own trash keeps 30 days,
     *  and the other two places match it. */
    const val DAYS = 30
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** How long Recently deleted keeps one, in milliseconds. */
    const val KEEP_MS = DAYS * DAY_MS

    /** The trashed name of [name]: TrashNames.nameFor. */
    internal fun nameFor(name: String, expiresAtMillis: Long): String = TrashNames.nameFor(name, expiresAtMillis)

    /** The original name and expiry of a trashed name: TrashNames.parse. */
    internal fun parse(trashedName: String): Pair<String, Long>? = TrashNames.parse(trashedName)

    fun isTrashedName(name: String): Boolean = TrashNames.parse(name) != null

    /** Whether a file in a chosen folder is in the trash: TrashNames.inFolder. */
    internal fun inFolder(name: String, documentId: String, restorable: Boolean): Pair<String, Long?>? =
        TrashNames.inFolder(name, documentId, restorable)

    // --- trash and restore ----------------------------------------------------

    /** Move one recording to the trash. Deleted means it is there now.
     *  Apart from the after-call notice's Delete and Undo, as [trashAll] is:
     *  a call too short for the rule, dropped as it is saved, is one. */
    fun trash(context: Context, uri: Uri, filePath: String?, name: String): DeleteResult = AfterCall.oneAtATime {
        move(context, uri, filePath, name).also { if (it is DeleteResult.Deleted) leftUnlessListed(context, setOf(name)) }
    }

    private fun move(context: Context, uri: Uri, filePath: String?, name: String): DeleteResult =
        RecordingLocation.of(uri, filePath).trash(context, name, System.currentTimeMillis() + KEEP_MS)

    /** Move these to the trash, asking once for whatever MediaStore will not
     *  take this app's word for. Each apart from the after-call notice's
     *  Delete and Undo (AfterCall.oneAtATime), as a restore and a delete for
     *  good are: run beside them, a pass of auto-delete trashed again a row
     *  that Delete had just moved, and MediaStore gives a row a new expiry at
     *  every trash, which Undo's pin no longer matched (1.19.1's review). */
    fun trashAll(context: Context, recordings: List<Recording>): BulkDeleteResult =
        inBulk(context, recordings, trashed = true) { AfterCall.oneAtATime { move(context, it.uri, it.filePath, it.name) } }

    /** Bring one back from the trash, as it was. Deleted means restored -
     *  and the notice the after-call Delete left for it, saying it is in
     *  Recently deleted, goes (AfterCall.settled). Apart from that notice's
     *  Delete and Undo (AfterCall.oneAtATime). */
    fun restore(context: Context, recording: Recording): DeleteResult = AfterCall.oneAtATime {
        restoreQuietly(context, recording).also { if (it is DeleteResult.Deleted) AfterCall.settled(context, recording.name) }
    }

    /** [restore], its notices left as they are: for that notice's own Undo,
     *  which puts the call's notice in its place once the recording is back
     *  (AfterCall.undo). */
    internal fun restoreQuietly(context: Context, recording: Recording): DeleteResult =
        recording.location.restore(context, recording.name)

    /** Bring all of these back, asking once for whatever MediaStore will not
     *  take this app's word for. [BulkDeleteResult.deleted] is the restored. */
    fun restoreAll(context: Context, recordings: List<Recording>): BulkDeleteResult =
        inBulk(context, recordings, trashed = false) { restore(context, it) }

    /**
     * [one] for each of [recordings], into the trash or out of it, and one
     * request for what MediaStore would not take this app's word for. Those
     * count as failed if the request cannot be made: left out of both
     * counts, they went unreported and stayed where they were.
     */
    private fun inBulk(
        context: Context,
        recordings: List<Recording>,
        trashed: Boolean,
        one: (Recording) -> DeleteResult,
    ): BulkDeleteResult {
        var done = 0
        var failed = 0
        val disputed = mutableListOf<Recording>()
        val moved = mutableListOf<Recording>()
        recordings.forEach { recording ->
            when (val result = one(recording)) {
                is DeleteResult.Deleted -> {
                    done++
                    moved += recording
                }
                is DeleteResult.NeedsConsent -> disputed += recording
                is DeleteResult.Failed -> {
                    failed++
                    Log.w(TAG, "trash: could not ${if (trashed) "trash" else "restore"} ${FileNames.forLog(recording.name)}", result.error)
                }
            }
        }
        // What left the list, once for the lot: one reading, after the
        // moves, not one a recording. A restore's notices are its own
        // (AfterCall.settled).
        if (trashed) leftUnlessListed(context, moved.mapTo(HashSet()) { it.name })
        val ask = MediaStoreRecordings.askToTrash(context, disputed.map { it.uri }, trashed)
        return outcome(done, failed, disputed, ask)
    }

    /**
     * Delete these for good, now, wherever each waits: Android's trash, a
     * chosen folder, app storage. Otherwise only time empties Recently
     * deleted; this is the user's own way to (2026-10-23), behind a question.
     * What MediaStore will not delete on this app's word - a recording from
     * before a reinstall - is asked about once, in Android's own dialog, as
     * trashing it was.
     */
    fun deleteForGood(context: Context, recordings: List<Recording>): BulkDeleteResult {
        var done = 0
        var failed = 0
        val disputed = mutableListOf<Recording>()
        val gone = mutableListOf<Recording>()
        recordings.forEach { recording ->
            when (AfterCall.oneAtATime { forGood(context, recording) }) {
                ForGood.GONE -> {
                    done++
                    gone += recording
                }
                ForGood.FAILED -> failed++
                ForGood.ASK -> disputed += recording
                ForGood.BACK -> Log.i(TAG, "trash: ${FileNames.forLog(recording.name)} was brought back meanwhile, not deleted")
            }
        }
        leftUnlessListed(context, gone.mapTo(HashSet()) { it.name }, goneForGood = gone)
        val ask = MediaStoreRecordings.askToDelete(context, disputed.map { it.uri })
        if (done > 0) Log.i(TAG, "trash: deleted $done recording(s) for good")
        return outcome(done, failed, disputed, ask)
    }

    private enum class ForGood { GONE, FAILED, ASK, BACK }

    /**
     * [recording] deleted for good, unless it is back in the list, and apart
     * from the after-call notice's Undo ([AfterCall.oneAtATime]): an Undo
     * between the screen's read and this brought it back, and MediaStore's
     * delete by its uri took the row restored - the recording the user had
     * just got back - and app storage counted the restored file as deleted,
     * taking its notice down (1.19's last review). The other way round, the
     * Undo found its copy there and its restore failed: "It is in Recently
     * deleted" of one gone. One found back in the list
     * ([RecordingLocation.back]) is neither deleted nor failed. Where the
     * provider gives a renamed file's old uri no answer - Android's own
     * folder provider, its document IDs being paths - one brought back is
     * not found so, and its delete fails: "could not", nothing deleted. One
     * gone, nothing by its name in its place, is what it always was: done
     * in app storage, failed elsewhere.
     */
    private fun forGood(context: Context, recording: Recording): ForGood = try {
        val location = recording.location
        if (location.back(context)) {
            ForGood.BACK
        } else {
            when (location.deleteForGood(context)) {
                true -> ForGood.GONE
                false -> ForGood.FAILED
                null -> ForGood.ASK
            }
        }
    } catch (t: Throwable) {
        Log.w(TAG, "trash: could not delete ${FileNames.forLog(recording.name)} for good", t)
        ForGood.FAILED
    }

    /** What goes with a recording that has left the list - trashed, deleted
     *  for good, either on a yes to Android's question (TrashActions), or
     *  gone by another app's hand: its notification (AfterCall.gone), and
     *  Share's copy of it once no app may still be reading it
     *  (ShareCopies.forget), a copy of the call that would otherwise stay
     *  until it went stale. */
    fun left(context: Context, name: String) {
        AfterCall.gone(context, name)
        ShareCopies.forget(context, name)
    }

    /**
     * [left] for each of [names] not in the list now, read once. A name is
     * listed once for each place it is in, and the copy just moved or deleted
     * need not be its only one: the notice and the Share copy are as much the
     * other's, which is still there to play. Until 1.19.1 each went with
     * either copy (1.19's lows). A list a place did not answer reads as it
     * is: the copy acted on is known to have gone, another by the name in
     * that place is not known of. A name still listed has its Moved notices
     * settled all the same (AfterCall.settled): one for a copy deleted for
     * good goes, its Undo having nothing to bring back (1.19.1's review).
     *
     * [goneForGood], recordings just deleted for good: by that same reading,
     * those with no copy by their name still listed have their calls marked
     * gone in the call ledger (CallLedger.noteGone), so the Calls tab says
     * "Recording deleted" of them whichever folder is read after; one with a
     * copy listed is the other's call, which plays (1.19.1's review, rounds
     * 2 and 3).
     */
    fun leftUnlessListed(context: Context, names: Set<String>, goneForGood: List<Recording> = emptyList()) {
        if (names.isEmpty() && goneForGood.isEmpty()) return
        val still = RecordingLibrary.listedNames(context)
        CallLedger.noteGone(context, goneForGood.filter { it.name !in still }.mapNotNull { it.startUtc })
        names.forEach { if (it in still) AfterCall.settled(context, it) else left(context, it) }
    }

    private fun outcome(done: Int, failed: Int, disputed: List<Recording>, ask: IntentSender?) =
        if (ask == null) BulkDeleteResult(done, failed + disputed.size, null)
        else BulkDeleteResult(done, failed, ask, disputed.map { it.name }, disputed)

    // --- what is in it --------------------------------------------------------

    /** Everything in the trash: RecordingLibrary.trashed. */
    fun list(context: Context): List<Recording> = RecordingLibrary.trashed(context)

    /**
     * Delete for good whatever has waited its [DAYS] days, in the two places
     * that trash by renaming. MediaStore needs none of this: Android empties
     * its own trash. How many went.
     */
    fun purgeExpired(context: Context, now: Long = System.currentTimeMillis()): Int =
        purgeExpired(context, now, RecordingLibrary.scan(context))

    /** The same, over what was just listed (RecordingLibrary.Scan). */
    internal fun purgeExpired(context: Context, now: Long, scan: RecordingLibrary.Scan): Int {
        val gone = FolderRecordings.purgeExpired(context, scan.documents, now) + AppRecordings.purgeExpired(scan.files, now)
        if (gone > 0) Log.i(TAG, "trash: removed $gone expired recording(s) for good")
        return gone
    }
}
