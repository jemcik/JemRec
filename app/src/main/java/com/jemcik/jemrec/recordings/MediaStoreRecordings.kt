package com.jemcik.jemrec.recordings

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.IOException

/** A recording in the phone's Recordings folder, through MediaStore. */
internal class MediaStoreItem(uri: Uri) : ProviderItem(uri) {

    override fun trash(context: Context, name: String, expiresAtMillis: Long): DeleteResult =
        MediaStoreRecordings.setTrashed(context, uri, trashed = true)

    override fun restore(context: Context, name: String): DeleteResult =
        MediaStoreRecordings.setTrashed(context, uri, trashed = false)

    /** Null is MediaStore's question for the user, not a failure. */
    override fun deleteForGood(context: Context): Boolean? = try {
        // Trashed rows included, as the restore's update must ask (setTrashed).
        // A delete by the recording's own uri reached its trashed row without
        // it as well, on the Android 17 emulator (2026-10-23, the emulator
        // check recently_deleted); asked anyway, as nothing promises that.
        context.contentResolver.delete(uri, MediaStoreRecordings.trashedToo()) > 0
    } catch (_: SecurityException) {
        null
    }

    /** Its row there, and its own IS_TRASHED clear - the row asked for by its
     *  uri, trashed or not. The uri outlives a restore, which is why a delete
     *  by it takes a row restored since as well. */
    override fun back(context: Context): Boolean = runCatching {
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.IS_TRASHED), MediaStoreRecordings.trashedToo(), null)
            ?.use { it.moveToFirst() && it.getInt(0) == 0 } == true
    }.getOrDefault(false)
}

/**
 * The phone's Recordings folder, through MediaStore: the default place.
 * Android has a trash of its own here (see Trash), and the requests for the
 * user's yes on what it does not count as this app's are its own too.
 */
internal object MediaStoreRecordings {

    private const val TAG = "JemRec"

    private val collection: Uri
        get() = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    /** The columns the list reads, by place: MediaStore's own names. */
    private val COLUMNS = arrayOf(
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.DISPLAY_NAME,
        MediaStore.Audio.Media.SIZE,
        MediaStore.Audio.Media.DATE_MODIFIED,
        MediaStore.Audio.Media.DURATION,
        MediaStore.Audio.Media.DATE_EXPIRES,
        MediaStore.MediaColumns.IS_TRASHED,
    )

    /** Somewhere to write [name] in Recordings/JemRec. */
    fun open(context: Context, name: String): RecordingStore.Target? = runCatching {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name)
            put(MediaStore.Audio.Media.MIME_TYPE, RecordingStore.MIME)
            put(MediaStore.Audio.Media.RELATIVE_PATH, RecordingStore.relativePath())
            // Hidden from other apps until the recording is finished, so a
            // half-written file never shows up in a music app mid-call.
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: error("MediaStore insert returned null")
        // A row made and not opened is let go here: no save knows of it, and
        // it would wait out Android's seven days (review, 2026-11-18).
        val pfd = runCatching { resolver.openFileDescriptor(uri, "rw") ?: error("openFileDescriptor returned null") }
            .onFailure { runCatching { resolver.delete(uri, null, null) } }
            .getOrThrow()

        RecordingStore.Target(
            name = name,
            descriptor = pfd,
            uri = uri,
            onFinish = { resolver.update(uri, published(), null, null) },
            onAbandon = { resolver.delete(uri, null, null) },
            nameWhenFinished = { RecordingStore.nameOf(context, uri) },
        )
    }.onFailure {
        Log.w(TAG, "store: could not write to ${RecordingStore.relativePath()}", it)
    }.getOrNull()

    /** Recordings/JemRec's rows and its trash, newest first. */
    class Listings(val kept: List<Recording>, val trashed: List<Recording>)

    /**
     * Recordings/JemRec's rows and its trash from ONE query, each row's
     * IS_TRASHED saying which. MediaStore knows each one's duration
     * already, which saves opening every file to ask how long it is. Null
     * if MediaStore could not be asked: read as empty, the pass over old
     * recordings took the standard folder for gone through
     * (OldRecordingPages; review, 2026-11-18). Two queries, as until
     * 1.16.1, a restore from Recently deleted between them found the
     * recording in neither, and its call read "Recording deleted" for that
     * reading of the Calls tab (1.16.1's review).
     */
    fun listings(context: Context): Listings? = runCatching {
        val both = inRecordingsFolder().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaStore.Audio.Media.DATE_MODIFIED} DESC")
        }
        val (trashed, kept) = marked(context, both).partition { it.second }
        Listings(kept.map { it.first }, trashed.map { it.first })
    }.onFailure { Log.w(TAG, "recordings: MediaStore query failed", it) }.getOrNull()

    /** The one selection: Recordings/JemRec, however the path is written. */
    private fun inRecordingsFolder() = Bundle().apply {
        putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ?")
        putStringArray(
            ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
            arrayOf("%${Environment.DIRECTORY_RECORDINGS}/${RecordingStore.FOLDER}%"),
        )
    }

    /** The rows [args] ask for, each with whether it is trashed, by its own
     *  IS_TRASHED. A trashed one has its expiry set. No cursor throws, as an
     *  error does: query "may return null if the underlying content provider
     *  returns null, or if it crashes" (ContentResolver, developer.android
     *  .com, read 2026-12-17), and read as empty, the after-call notice's
     *  Undo said "deleted for good" of a recording in Recently deleted (1.19's
     *  review). The chosen folder's listing does the same, as BCR does
     *  ("Query returned null cursor", DocumentFileExtensions.kt, 8c80dc6). */
    private fun marked(context: Context, args: Bundle): List<Pair<Recording, Boolean>> {
        val out = mutableListOf<Pair<Recording, Boolean>>()
        (context.contentResolver.query(collection, COLUMNS, args, null) ?: error("MediaStore gave no answer")).use { cursor ->
            while (cursor.moveToNext()) {
                val trashed = cursor.getInt(6) != 0
                val shown = cursor.getString(1) ?: continue
                val uri = ContentUris.withAppendedId(collection, cursor.getLong(0))
                // Android's own pending row is left out of this query. One made
                // through a chosen folder that is this one has no such mark.
                if (!trashed && cursor.getLong(2) == 0L && RecordingStore.holdsNothing(context, uri)) continue
                val recording = Recordings.describe(
                    // Android renames the file on disk while it is trashed,
                    // and the name column follows it; the original is inside.
                    name = if (trashed) TrashNames.parse(shown)?.first ?: shown else shown,
                    uri = uri,
                    sizeBytes = cursor.getLong(2),
                    durationMillis = cursor.getLong(4),
                    // DATE_MODIFIED is in SECONDS, not milliseconds. Treating
                    // it as millis dates every recording to January 1970.
                    // The same in the trash, or a recording would change its
                    // time on the way in.
                    whenMillis = cursor.getLong(3) * 1000,
                )
                out += (if (trashed) recording.copy(expiresAtMillis = cursor.getLong(5) * 1000) else recording) to trashed
            }
        }
        return out
    }

    /** Including trashed rows, or a restore matches nothing: they are left
     *  out of every query and update by default. */
    fun trashedToo() = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE) }

    private fun published() = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }

    /** Pending rows included as well as trashed ones: what a save cut short
     *  left (SaveJournal) is still pending. Asked anyway: by an item's own
     *  uri MediaProvider already includes both (its AUDIO_MEDIA_ID match),
     *  and "by default, pending items are filtered away" is said of
     *  collections (MediaStore.QUERY_ARG_MATCH_PENDING). */
    private fun everyRow() = trashedToo().apply { putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE) }

    /** What is at [uri] of a save cut short; null where MediaStore would not
     *  say - its query's null cursor, an error - which is never "gone". */
    fun leftAt(context: Context, uri: Uri): SaveJournal.Left? = runCatching {
        context.contentResolver.query(
            uri, arrayOf(MediaStore.Audio.Media.IS_PENDING, MediaStore.Audio.Media.SIZE), everyRow(), null,
        )?.use { c ->
            when {
                !c.moveToFirst() -> SaveJournal.Left.MISSING
                c.getInt(0) == 1 -> SaveJournal.Left.PENDING
                c.getLong(1) <= 0L -> SaveJournal.Left.MISSING
                else -> SaveJournal.Left.THERE
            }
        }
    }.onFailure { Log.w(TAG, "store: could not ask MediaStore about a row a save left", it) }.getOrNull()

    /** A row a save cut short left written whole, published. */
    fun publishLeft(context: Context, uri: Uri): Boolean = runCatching {
        context.contentResolver.update(uri, published(), everyRow()) > 0
    }.onFailure { Log.w(TAG, "store: a row left pending could not be published", it) }.getOrDefault(false)

    /** A row a save cut short left part written: deleted, pending as it is.
     *  Whether it went. */
    fun deleteLeft(context: Context, uri: Uri): Boolean = runCatching {
        context.contentResolver.delete(uri, everyRow()) > 0
    }.onFailure { Log.w(TAG, "store: a row left pending could not be deleted", it) }.getOrDefault(false)

    fun setTrashed(context: Context, uri: Uri, trashed: Boolean): DeleteResult = try {
        if (trashed && isTrashed(context, uri)) {
            // In the trash already - moved meanwhile by the notice's Delete
            // or another app: there now, which is all a trash says. Set again,
            // MediaProvider would give it a new expiry and file name
            // (FileUtils.computeDataFromValues, AOSP MediaProvider a183e2b,
            // read 2026-12-18), which the notice's Undo no longer matched
            // (1.19.1's review).
            DeleteResult.Deleted
        } else {
            val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, if (trashed) 1 else 0) }
            val rows = context.contentResolver.update(uri, values, trashedToo())
            if (rows > 0) DeleteResult.Deleted
            else DeleteResult.Failed(IOException("MediaStore changed no rows for [$uri]"))
        }
    } catch (e: SecurityException) {
        // Not ours as far as MediaStore is concerned - typically a recording
        // made before a reinstall. The user still owns it, and can say so.
        Log.i(TAG, "trash: need the user's consent for [$uri]")
        askToTrash(context, listOf(uri), trashed)?.let { DeleteResult.NeedsConsent(it) } ?: DeleteResult.Failed(e)
    } catch (t: Throwable) {
        DeleteResult.Failed(t)
    }

    /** Whether the row at [uri] is gone: asked by its own uri, trashed rows
     *  included, and no row answered. A read that fails, or no cursor,
     *  says no: not known gone. Android's yes to its delete question is no
     *  proof - its PermissionActivity catches a failed delete and answers
     *  RESULT_OK all the same (AOSP MediaProvider, onPositiveAction). */
    fun isGone(context: Context, uri: Uri): Boolean = runCatching {
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), trashedToo(), null)
            ?.use { it.count == 0 } == true
    }.getOrDefault(false)

    /** Whether the row at [uri] is in the trash: asked by its own uri,
     *  trashed rows included. A read that fails says no, and the update
     *  goes ahead as before. */
    private fun isTrashed(context: Context, uri: Uri): Boolean = runCatching {
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.IS_TRASHED), trashedToo(), null)
            ?.use { it.moveToFirst() && it.getInt(0) == 1 } == true
    }.getOrDefault(false)

    /** One request for all of [uris], into the trash or out of it; null if
     *  there are none, or it cannot be made. */
    fun askToTrash(context: Context, uris: List<Uri>, trashed: Boolean): IntentSender? =
        if (uris.isEmpty()) null
        else runCatching { MediaStore.createTrashRequest(context.contentResolver, uris, trashed).intentSender }
            .getOrNull()

    /** The same, to delete them for good. */
    fun askToDelete(context: Context, uris: List<Uri>): IntentSender? =
        if (uris.isEmpty()) null
        else runCatching { MediaStore.createDeleteRequest(context.contentResolver, uris).intentSender }
            .getOrNull()
}
