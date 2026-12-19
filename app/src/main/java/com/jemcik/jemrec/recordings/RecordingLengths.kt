package com.jemcik.jemrec.recordings

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import com.jemcik.jemrec.audio.OggPages
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * How long each recording plays, where nothing on the phone says: in a chosen
 * folder and in app storage, trashed or not. MediaStore knows its own rows'
 * (MediaStoreRecordings).
 *
 * Each is read from its file once, and remembered. Until 1.19.2 every one was
 * opened at every reading of the list, one after another: 14.6 ms a file on
 * the OnePlus 13, so a chosen folder of 2,000 took 29 s each time JemRec was
 * opened or come back to, and each opening of the Calls tab (2026-12-18;
 * issue #211). CallVault had the same and keeps each recording's length
 * ("2.2.0", bcfab70); the player app Voice keeps what it reads of a file by
 * its address, date and size (acff2c3).
 *
 * KEPT BY NAME, SIZE AND DATE, under a hash of the three: a file written
 * since is another to it and is read again - the keep mark writes its file
 * (RecordingTags) - and no name is in the store, which can hold a caller's.
 * Moved to Recently deleted and back a recording keeps all three (its own
 * name is what is asked by, not the trash's). Not kept: a length not found,
 * asked for again at the next reading; one of a file whose size or date its
 * place does not say, which could not be told from the next.
 *
 * What is no longer listed goes ([prune]), so it does not grow with every
 * recording ever deleted.
 */
internal object RecordingLengths {

    private const val TAG = "JemRec"

    /** A preferences file of its own, read whole: 2,000 are about 110 KB. */
    private const val FILE = "jemrec_lengths"

    /** How many are read before they are kept: a first reading cut short -
     *  JemRec closed from Recents - goes on from there at the next. */
    internal const val KEPT_EVERY = 200

    /** One some at a time: a reading begun while another reads the same
     *  folder for the first time - the Calls tab tapped, a call saved - finds
     *  what that one has read since, instead of reading every file again
     *  beside it. In turn: a folder chosen instead of a slow one waits for
     *  one part of that, not for all of it. */
    private val reading = ReentrantLock(true)

    /** One recording asked after: its own name, trashed or not, where it is,
     *  its size - null where its place does not say - and its file's date. */
    class Asked(val name: String, val uri: Uri, val sizeBytes: Long?, val modifiedMillis: Long) {
        /** What its length is kept under; null, nothing to tell it by: its
         *  place gives no date, or no size - 0 is one it does not know, for
         *  a file that is listed (RecordingStore.holdsNothing). Once: a
         *  reading asks by it, and prunes by it. */
        internal val key: String? by lazy {
            sizeBytes?.takeIf { it > 0L && modifiedMillis > 0L }?.let { WaveformCache.hashOf("$name\n$it\n$modifiedMillis") }
        }
    }

    private fun store(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Each of [asked]'s length in milliseconds, in its order; 0 where the
     *  file does not say. Opens those not kept: off the main thread. */
    fun of(context: Context, asked: List<Asked>): LongArray {
        val store = store(context)
        fun kept(i: Int) = asked[i].key?.let { store.getLong(it, 0L) } ?: 0L
        val lengths = LongArray(asked.size, ::kept)
        // Not one still being written: it is not in the list (RecordingLibrary),
        // and what its file says now is not its length.
        val unknown = asked.indices.filter { lengths[it] <= 0L && !Waveforms.isBeingWritten(asked[it].name) }
        if (unknown.isEmpty()) return lengths
        val from = SystemClock.elapsedRealtime()
        var opened = 0
        for (part in unknown.chunked(KEPT_EVERY)) reading.withLock {
            part.forEach { lengths[it] = kept(it) }
            val some = part.filter { lengths[it] <= 0L }
            sideBySide(some.size) { lengths[some[it]] = read(context, asked[some[it]].uri) }
            store.edit {
                for (i in some) asked[i].key?.takeIf { lengths[i] > 0L }?.let { putLong(it, lengths[i]) }
            }
            opened += some.size
        }
        if (opened > 0) Log.i(
            TAG,
            "lengths: $opened of ${asked.size} read from their files in ${SystemClock.elapsedRealtime() - from} ms" +
                unknown.count { lengths[it] <= 0L }.let { if (it > 0) ", $it did not say" else "" },
        )
        return lengths
    }

    /** Forget all but [listed]'s: everything the places these are kept for
     *  hold, trashed and not, from a listing in which they answered. */
    fun prune(context: Context, listed: List<Asked>) {
        val store = store(context)
        val gone = store.all.keys - listed.mapNotNullTo(HashSet()) { it.key }
        if (gone.isNotEmpty()) store.edit { gone.forEach(::remove) }
    }

    /** By the file's last page, and where that does not settle it - not
     *  JemRec's own kind of file, cut short, or a place that gives no file to
     *  look at the end of - as Android works it out. A recording whose length
     *  cannot be read still plays, and is still worth listing: it shows
     *  "--:--" rather than being hidden. */
    private fun read(context: Context, uri: Uri): Long = fromLastPage(context, uri) ?: fromAndroid(context, uri)

    private fun fromLastPage(context: Context, uri: Uri): Long? = runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            val file = FileInputStream(pfd.fileDescriptor).channel
            OggPages.millis(
                { offset, into, at, length -> file.read(ByteBuffer.wrap(into, at, length), offset) },
                pfd.statSize,
            )
        }
    }.getOrNull()?.takeIf { it > 0L }

    private fun fromAndroid(context: Context, uri: Uri): Long = try {
        MediaMetadataRetriever().use { retriever ->
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
        }
    } catch (t: Throwable) {
        0L
    }
}
