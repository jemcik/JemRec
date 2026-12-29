package com.jemcik.jemrec.recordings

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.io.File

/**
 * Which places answered one read of them ([RecordingLibrary.Scan]): the
 * chosen folder, at [tree], and MediaStore; app storage always does. A
 * recording in neither list is gone only from a place that answered
 * (1.19's lows, E1; CallVault's rule alike: "a caller must never delete
 * data on UNKNOWN", DocumentProbe.kt, bcfab70) - asked of the recording's
 * own place wherever it is known, as one place silent says nothing of the
 * others (1.19.1).
 */
data class PlacesAnswered(
    private val folder: Boolean = true,
    private val standard: Boolean = true,
    /** The folder chosen as it was read, null for none; [treeRead], the
     *  reading says which it read - not a stand-in list, nor every place
     *  taken as answered before any reading. */
    private val tree: Uri? = null,
    private val treeRead: Boolean = false,
) {
    /** Every place: what is asked where a recording's place is not known -
     *  the waveforms' prune, and a link or a call ledger entry from before
     *  1.19.1, which has none. */
    val all: Boolean get() = folder && standard

    /** Whether [location]'s own place answered. A document under another
     *  folder than the one chosen now is in a place that was not read: its
     *  Undo said "deleted for good" of a copy left in the folder chosen
     *  before (1.19.1's review). */
    internal fun answered(location: RecordingLocation): Boolean = when (location) {
        is AppFile -> true
        is MediaStoreItem -> standard
        is FolderDocument -> folder && (!treeRead || tree != null && underTree(location.uri, tree))
    }

    /** By a place as [placeOf] wrote it - on a notification's link, in the
     *  call ledger; null, one from before 1.19.1, by every place. */
    fun answered(place: String?): Boolean = when (place) {
        null -> all
        IN_APP, GONE -> true
        IN_STANDARD -> standard
        else -> folder && (!treeRead || tree != null && underTree(place.toUri(), tree))
    }

    companion object {
        private const val IN_APP = "app"
        private const val IN_STANDARD = "media"

        /** No place holds it: deleted for good by JemRec
         *  (CallLedger.noteGone), or never saved - a call that only rang -
         *  known gone, whichever folder is read now. */
        const val GONE = "gone"

        /** Where a recording at [uri] - [filePath] for app storage - was
         *  saved, said short: app storage, MediaStore, or the chosen
         *  folder's tree, which says which folder. Not its name, which can
         *  hold a caller's: it is kept a week in the call ledger. A
         *  document with no tree in its uri gives null - every place is
         *  asked - never its own uri, which holds the name. */
        fun placeOf(uri: Uri, filePath: String?): String? = when (RecordingLocation.of(uri, filePath)) {
            is AppFile -> IN_APP
            is MediaStoreItem -> IN_STANDARD
            else -> runCatching {
                DocumentsContract.buildTreeDocumentUri(uri.authority, DocumentsContract.getTreeDocumentId(uri)).toString()
            }.getOrNull()
        }

        /** Whether [uri], a document's or a tree's, is in [tree]. */
        private fun underTree(uri: Uri, tree: Uri): Boolean = runCatching {
            uri.authority == tree.authority && DocumentsContract.getTreeDocumentId(uri) == DocumentsContract.getTreeDocumentId(tree)
        }.getOrDefault(false)
    }
}

/**
 * What is on the phone: the recordings and Recently deleted, read together.
 *
 * Everywhere a recording might be, because the default moved: recordings now
 * go to the phone's standard Recordings folder, a user may have chosen
 * somewhere else, and older ones are still in app storage from before.
 * Listing only the current default would make a user's earlier calls silently
 * vanish from the app.
 *
 * A chosen folder and app storage hold the live and the trashed side by side,
 * so one listing of each ([Scan]) answers for both: the screen's refresh and
 * auto-delete's pass each asked a chosen folder twice, and a recording moved
 * between the two questions was in both lists or in neither.
 */
internal object RecordingLibrary {

    /** What the screens show, and which places [answered]: where one did
     *  not, a recording in neither list may be in it still - not
     *  "deleted", not "no longer there", its waveform kept. */
    data class Library(val recordings: List<Recording>, val trashed: List<Recording>, val answered: PlacesAnswered = PlacesAnswered()) {
        /** Whether every place answered. */
        val whole: Boolean get() = answered.all
    }

    /** The places listed: the folder chosen and app storage whole, trashed
     *  or not, and Recordings/JemRec's rows and its trash as MediaStore gives
     *  them - asked once, in one query, where used (MediaStoreRecordings
     *  .listings: in two, a restore between them was in neither).
     *  [folderListed]: false if the folder chosen could not be listed, its
     *  [documents] then none; [standardListed], whether MediaStore
     *  answered. */
    class Scan(
        val documents: List<FolderRecordings.Document>,
        val files: List<File>,
        val folderListed: Boolean,
        context: Context,
        /** The folder chosen as it was listed; null, none. */
        val tree: Uri? = null,
    ) {
        private val app = context.applicationContext
        private val stored by lazy { MediaStoreRecordings.listings(app) }

        /** App storage's [files], each with what its length is asked by. */
        val inApp: List<Pair<File, RecordingLengths.Asked>> by lazy { files.mapNotNull { AppRecordings.asked(app, it) } }
        val inStandard: List<Recording> get() = stored?.kept.orEmpty()
        val inStandardTrash: List<Recording> get() = stored?.trashed.orEmpty()
        val standardListed: Boolean get() = stored != null
        val answered: PlacesAnswered get() = PlacesAnswered(folderListed, standardListed, tree, treeRead = true)
    }

    /** The folder's files - old names Honor's Phone app cannot read put
     *  right first (HonorRenames) - app storage's, and MediaStore's. */
    fun scan(context: Context): Scan {
        val tree = RecordingStore.treeUri(context)
        val listed = FolderRecordings.listing(context, tree)?.let { HonorRenames.fix(context, it, tree) }
        return Scan(listed ?: emptyList(), AppRecordings.files(context), folderListed = listed != null, context, tree)
    }

    /** The recordings and Recently deleted, from one [Scan]. Only the debug
     *  build's invented list has no trash. */
    fun read(context: Context): Library {
        // A stand-in with an expiry is in Recently deleted, as a real one is.
        Recordings.override?.let { stand ->
            val all = stand(context)
            return Library(all.filter { it.expiresAtMillis == null }, all.filter { it.expiresAtMillis != null })
        }
        val scan = scan(context)
        val recordings = list(context, scan)
        val trashed = trashed(context, scan)
        // Only from a listing the folder answered: lost a while, it would
        // have every recording's length read again when it came back. And
        // only the folder chosen still: a reading of the one before, ending
        // after the new one's, would forget the new one's (1.19.2's review).
        if (scan.folderListed && scan.tree == RecordingStore.treeUri(context)) {
            RecordingLengths.prune(context, scan.documents.map { it.asked } + scan.inApp.map { it.second })
        }
        return Library(recordings, trashed, scan.answered)
    }

    /** Every copy [scan] found outside Recently deleted, a row each, as
     *  found: the list below keeps one a name. */
    internal fun copies(context: Context, scan: Scan): List<Recording> =
        scan.inStandard + FolderRecordings.list(context, scan.documents) + AppRecordings.list(context, scan.inApp)

    /** Every recording, newest first. */
    fun list(context: Context, scan: Scan = scan(context), withCallers: Boolean = true): List<Recording> {
        val listed = copies(context, scan)
            // Not a recording yet. Its file is there under its name as it fills,
            // in a chosen folder or app storage, and that is known only here,
            // in the process writing it (RecordingStore.open).
            .filterNot { Waveforms.isBeingWritten(it.name) }
            .distinctBy { it.name }
            // By when the call was, not by name: a name can start with the
            // caller now (FileNames.Format.HONOR).
            .sortedWith(compareByDescending<Recording> { it.startedAtMillis ?: 0L }.thenByDescending { it.name })
        // What the files say of themselves, for any the preferences have not
        // heard of: every one, after a reinstall (RecordingTags). Before the
        // marks are read - and auto-delete reads them from here.
        RecordingMarks.recover(context, listed)
        val marked = RecordingMarks.Starts.onto(context, RecordingMarks.onto(context, listed))
        // Numbered once each part's call start is on it (Starts), and which
        // way its call went: until 1.29.1 a part of a call that came in,
        // renamed since by the user, was counted among the calls made, and
        // neither it nor the call's other part was numbered.
        val found = PartNumbers.numbered(RecordingMarks.withNoted(context, marked))
        return if (withCallers) RecordingMarks.withCallers(context, found) else found
    }

    /**
     * Everything in the trash, soonest to go first, and last what does not
     * say when it goes (TrashNames.inFolder). Each has [Recording.name] as it
     * was before, and [Recording.expiresAtMillis] set where it is known.
     *
     * Every copy of a name, each its own row, unlike the list: a row of the
     * list stands for a call, but here each is a file with a time left, and
     * one not shown could be neither restored nor deleted, and went unseen
     * when its time was up. Delete all for good left it there. [Recording.uri]
     * tells them apart. But one file is one row: with Recordings/JemRec itself
     * chosen as the folder, a trashed file is both MediaStore's row and the
     * folder's document, by one name and, in the file's name as in
     * DATE_EXPIRES, one expiry (the emulator check name_taken holds the two
     * equal); its second row would fail on the first's restore, and count
     * twice in Delete all for good's question.
     */
    fun trashed(context: Context, scan: Scan = scan(context)): List<Recording> {
        val inMediaStore = scan.inStandardTrash
        val sameFile = inMediaStore.mapTo(HashSet()) { it.name to it.expiresAtMillis }
        val found = (
            inMediaStore +
                FolderRecordings.trashed(context, scan.documents).filter { (it.name to it.expiresAtMillis) !in sameFile } +
                AppRecordings.trashed(context, scan.inApp)
            )
            .sortedWith(compareBy(nullsLast()) { it.expiresAtMillis })
        return RecordingMarks.withCallers(context, RecordingMarks.Starts.onto(context, found))
    }

    /** Where recordings are by name: those [listed], and each name's copies
     *  in Recently deleted ([trashed]); and which places answered: a name
     *  in neither may still be in one that did not ([answered]). */
    class Whereabouts(
        val listed: Set<String>,
        val trashed: Map<String, List<Recording>>,
        private val places: PlacesAnswered,
    ) {
        /** Whether [location]'s own place answered, so that a recording of
         *  it found in neither list is gone from there. By the recording's
         *  place, not every place: a chosen folder lost said "Could not
         *  delete" of a recording in the standard folder another app had
         *  trashed, and "Could not reach the recording's folder" of one
         *  deleted for good (1.19's lows, D and G3). */
        internal fun answered(location: RecordingLocation): Boolean = places.answered(location)
    }

    /**
     * [Whereabouts] from one [Scan], no file opened for its length - only an
     * empty one, to tell a save under way, as [list] does: what the
     * after-call notice's Delete and Undo ask, in a broadcast (AfterCall).
     * [list] opens each file of a chosen folder and app storage whose length
     * it does not know yet (RecordingLengths), and reads the marks of any it
     * has not heard of - all of them after a reinstall - and goAsync's work is still to be "relatively
     * responsive", blocking the broadcasts after it until done
     * (BroadcastReceiver.goAsync, developer.android.com, read 2026-12-17).
     * Listed as [list] lists, less its other filters: a file still being
     * written is not a notice's. The debug build's invented list is not
     * read: a notice's recording is a real one.
     */
    fun whereabouts(context: Context): Whereabouts {
        val scan = scan(context)
        val listed = listedNames(context, scan)
        // One file one copy, as [trashed] has it: Recordings/JemRec chosen
        // as the folder, a trashed file is MediaStore's row and the folder's.
        val sameFile = scan.inStandardTrash.mapTo(HashSet()) { it.name to it.expiresAtMillis }
        val trashed = (
            scan.inStandardTrash +
                FolderRecordings.trashed(context, scan.documents, durations = false)
                    .filter { (it.name to it.expiresAtMillis) !in sameFile } +
                AppRecordings.trashed(context, scan.inApp, durations = false)
            ).groupBy { it.name }
        return Whereabouts(listed, trashed, scan.answered)
    }

    /** The names [list] lists, from one [Scan], no file opened for its
     *  length ([whereabouts]): what a move or a delete for good asks of
     *  what is left (Trash.leftUnlessListed). Until 1.19.1 that read the
     *  whole list - every file of a chosen folder opened, callers looked up
     *  - after each move, from the notice's Delete in a broadcast too, and
     *  auto-delete read it from its pass's own listing, taken before the
     *  moves: with Recordings/JemRec chosen as the folder, the folder's
     *  document of a row just moved still read as listed (1.19.1's review). */
    fun listedNames(context: Context, scan: Scan = scan(context)): Set<String> {
        val listed = HashSet<String>()
        scan.inStandard.mapTo(listed) { it.name }
        scan.documents.filter { FolderRecordings.listed(context, it) }.mapTo(listed) { it.name }
        scan.files.filter(AppRecordings::listed).mapTo(listed) { it.name }
        return listed
    }

    private val _changed = MutableSharedFlow<String>(extraBufferCapacity = 16)

    /** Something on the disk changed - a call saved, a recording removed:
     *  an open list reads it again. Says which, for a line in the log. */
    val changed: SharedFlow<String> = _changed.asSharedFlow()

    fun announce(name: String) {
        _changed.tryEmit(name)
    }
}
