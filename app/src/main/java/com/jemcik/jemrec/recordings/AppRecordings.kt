package com.jemcik.jemrec.recordings

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream

/**
 * A recording in app-private storage, as a file: a FileProvider uri can be
 * read, and refuses to be deleted (see Recording.filePath). Trashed by a
 * rename, as in a chosen folder (see Trash).
 */
internal class AppFile(private val file: File) : RecordingLocation {

    override fun trash(context: Context, name: String, expiresAtMillis: Long): DeleteResult {
        if (!file.exists()) return DeleteResult.Deleted
        val target = AppRecordings.free(file.parentFile, TrashNames.nameFor(name, expiresAtMillis))
        return if (file.renameTo(target)) DeleteResult.Deleted
        else DeleteResult.Failed(IOException("could not move $file to the trash"))
    }

    override fun restore(context: Context, name: String): DeleteResult {
        val target = AppRecordings.free(file.parentFile, name)
        return if (file.renameTo(target)) DeleteResult.Deleted
        else DeleteResult.Failed(IOException("could not restore $file"))
    }

    override fun deleteForGood(context: Context): Boolean = !file.exists() || file.delete()

    /** Its trashed name gone, and its own name there: a restore renames
     *  it. Gone with no file by its name, it was deleted - which a delete
     *  for good counts as done ([deleteForGood]). */
    override fun back(context: Context): Boolean {
        val (name, _) = TrashNames.parse(file.name) ?: return file.isFile
        return !file.exists() && File(file.parentFile, name).isFile
    }

    override fun read(context: Context): InputStream = FileInputStream(file)

    override fun change(context: Context): ParcelFileDescriptor? =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE)
}

/** App-private storage: recordings from before the standard folder was the
 *  default, and the last resort when neither other place will take one. */
internal object AppRecordings {

    private const val TAG = "JemRec"

    private fun folder(context: Context) = File(context.getExternalFilesDir(null), "recordings")

    /** Somewhere to write [name], the last resort. */
    fun open(context: Context, name: String): RecordingStore.Target? = runCatching {
        val dir = folder(context).apply { mkdirs() }
        // A new file, as MediaStore's row and a document are new: a file of
        // the name may be a part of this very call, published when another
        // part was not, and this a retry of the whole. It was truncated, and
        // deleted with the retry if that failed too, and the recorder's copy
        // given up a week on.
        val file = free(dir, name)
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_READ_WRITE)
        RecordingStore.Target(
            file.name,
            pfd,
            uriOf(context, file),
            filePath = file.absolutePath,
            onFinish = {},
            onAbandon = { file.delete() },
        )
    }.onFailure {
        Log.e(TAG, "store: nowhere at all to write a recording", it)
    }.getOrNull()

    /**
     * [name] in [dir], or, if a file has it, what Android's own providers
     * make of a name that is taken: a rename replaces what is there, an open
     * writes over it, and a recording cannot be made again. An empty file is no
     * recording: a save killed before its copy in leaves one, and its retry
     * may have the name.
     */
    fun free(dir: File?, name: String): File {
        val asked = File(dir, name)
        if (!asked.exists() || asked.length() == 0L) return asked
        val stem = name.substringBeforeLast('.')
        val extension = name.substringAfterLast('.')
        return generateSequence(1) { it + 1 }
            .map { File(dir, "$stem ($it).$extension") }
            .first { !it.exists() }
    }

    /** The files there, newest first, trashed or not. */
    fun files(context: Context): List<File> =
        folder(context)
            .listFiles()
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    /** The files there, less the empty and the trashed. */
    fun list(context: Context, files: List<Pair<File, RecordingLengths.Asked>>): List<Recording> =
        described(context, files.filter { listed(it.first) }, durations = true)

    /** What [file]'s length is asked by (RecordingLengths) - its own name,
     *  trashed or not - with the file; null for one FileProvider has no uri
     *  for. */
    fun asked(context: Context, file: File): Pair<File, RecordingLengths.Asked>? = runCatching {
        val name = TrashNames.parse(file.name)?.first ?: file.name
        file to RecordingLengths.Asked(name, uriOf(context, file), file.length(), file.lastModified())
    }.getOrNull()

    private fun described(context: Context, files: List<Pair<File, RecordingLengths.Asked>>, durations: Boolean): List<Recording> {
        val lengths = if (durations) RecordingLengths.of(context, files.map { it.second }) else LongArray(files.size)
        return files.mapIndexed { i, (file, asked) ->
            Recordings.describe(asked.name, asked.uri, asked.sizeBytes ?: 0L, lengths[i], asked.modifiedMillis)
                .copy(filePath = file.absolutePath)
        }
    }

    /** Whether [list] lists [file]. */
    fun listed(file: File): Boolean = file.isFile && file.length() > 0 && TrashNames.parse(file.name) == null

    /** What is in the trash there. With no [durations], no file is opened
     *  to ask for its length (RecordingLibrary.whereabouts). */
    fun trashed(context: Context, files: List<Pair<File, RecordingLengths.Asked>>, durations: Boolean = true): List<Recording> {
        val trashed = files.filter { TrashNames.parse(it.first.name) != null }
        return described(context, trashed, durations)
            .mapIndexed { i, it -> it.copy(expiresAtMillis = TrashNames.parse(trashed[i].first.name)?.second) }
    }

    /** Delete for good what has waited its time, by [now]. How many went. */
    fun purgeExpired(files: List<File>, now: Long): Int = files.count { file ->
        val (_, expires) = TrashNames.parse(file.name) ?: return@count false
        expires <= now && file.delete()
    }

    /** A file's content uri, as the list and the notification carry it, and
     *  a shared copy beside it (MainViewModel): file_paths.xml says which. */
    fun uriOf(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.recordings", file)
}
