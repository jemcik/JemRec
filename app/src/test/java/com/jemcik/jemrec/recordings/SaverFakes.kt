package com.jemcik.jemrec.recordings

import com.jemcik.jemrec.audio.AudioStream
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.ContactsContract
import com.jemcik.jemrec.audio.OggSink
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.robolectric.Robolectric
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The recorder, the writer and the storage, for the saver's tests: what
 * RecordingSaver's seams take in place of CaptureDaemon, OpusOggWriter and
 * RecordingStore.open. [install] puts them in, [restore] puts today's back.
 */
internal class SaverFakes(private val context: Context) {

    // ---- the recorder ------------------------------------------------------

    /** The recorder's files, by name, as the bytes it would stream. */
    // Written on the saving thread, read on the test's: thread-safe, all of them.
    val files: MutableMap<String, ByteArray> = ConcurrentHashMap()
    val fetched: MutableList<String> = CopyOnWriteArrayList()
    val deleted: MutableList<String> = CopyOnWriteArrayList()
    @Volatile var unreachable = false

    @Volatile var deletes = true

    /** What LIST answers; null for a recorder that could not be asked. */
    @Volatile var listing: List<String>? = emptyList()
    /** Whether the listing is known whole - false, an older recorder's,
     *  with no end to it (DaemonClient.Listing). */
    @Volatile var listingWhole = true
    /** The file LIST says is being written ("open <name>", 1.16.1):
     *  held, as the recorder's own pending list counts it, never fetched. */
    @Volatile var listingOpen: List<String> = emptyList()
    @Volatile var listed = 0

    /** Called as each fetch begins, on the saving thread. */
    @Volatile var onFetch: (String) -> Unit = {}

    /** Whether its fetches start with the length, as a recorder of 1.2 or
     *  later answers; false, as one from before. */
    @Volatile var lengthFirst = true

    /** What the question before a fetch found the recorder to send: as it
     *  does, unless set - null, the question unanswered; or wrong, the
     *  recorder replaced between the question and the fetch. */
    @Volatile var asked: (() -> Boolean?)? = null

    /** Where a fetch's reply stops, in bytes, as if the recorder ended
     *  then; null for the whole reply. */
    @Volatile var cutAfter: Int? = null

    /** Called as each delete begins. */
    @Volatile var onDelete: (String) -> Unit = {}

    /** A fetch waits on this, when set, until [release]. */
    @Volatile private var gate: CountDownLatch? = null
    @Volatile private var entered: CountDownLatch? = null

    fun hold() {
        entered = CountDownLatch(1)
        gate = CountDownLatch(1)
    }

    fun awaitHeld() = check(entered!!.await(10, TimeUnit.SECONDS)) { "nothing fetched" }

    fun release() {
        gate?.countDown()
    }

    val daemon = object : RecordingSaver.DaemonFiles {
        override suspend fun fetch(context: Context, name: String): AudioStream.Fetched {
            fetched += name
            onFetch(name)
            gate?.let { held ->
                entered?.countDown()
                held.await(10, TimeUnit.SECONDS)
            }
            // Where the recorder's own fetch, returning from its I/O thread,
            // finds the save cancelled meanwhile.
            currentCoroutineContext().ensureActive()
            if (unreachable) throw IOException("connection refused")
            // What the recorder answers in the codec id's place for a file it no longer has.
            val said = asked?.invoke() ?: lengthFirst.takeIf { asked == null }
            val file = files[name] ?: return AudioStream.Fetched(Canned("gone".toByteArray(Charsets.US_ASCII)), said)
            // A recorder of 1.2 or later says the length first (Wire.FETCH_LENGTH);
            // [cutAfter] ends the transfer early, as a recorder ended in the
            // middle of it does.
            val sent = if (lengthFirst) java.nio.ByteBuffer.allocate(8).putLong(file.size.toLong()).array() + file else file
            return AudioStream.Fetched(Canned(cutAfter?.let { sent.copyOf(minOf(it, sent.size)) } ?: sent), said)
        }

        override suspend fun delete(context: Context, name: String): Boolean {
            onDelete(name)
            if (!deletes) return false
            deleted += name
            files.remove(name)
            return true
        }


        override suspend fun listing(context: Context): com.jemcik.jemrec.recorder.DaemonClient.Listing? {
            listed++
            return listing?.let { com.jemcik.jemrec.recorder.DaemonClient.Listing(it, listingWhole, listingOpen) }
        }
    }

    /** An unconnected socket whose input is [bytes]: all AudioStream asks of one. */
    private class Canned(private val bytes: ByteArray) : Socket() {
        override fun getInputStream(): InputStream = ByteArrayInputStream(bytes)
    }

    // ---- the writer --------------------------------------------------------

    /** Every writer made, with where it wrote. */
    val sinks: MutableList<Sink> = CopyOnWriteArrayList()
    @Volatile var finishes = true
    @Volatile var writerFails = false

    /** Writers that take nothing: a muxer that never started. */
    @Volatile var silent = false

    /** Writes each packet's bytes, one after another: what the part's file
     *  then holds says which packets went where. */
    inner class Sink(val fd: FileDescriptor) : OggSink {
        private val out = FileOutputStream(fd)
        override var packets = 0L
        override val durationSeconds: Double get() = packets * 0.02

        override fun write(data: ByteArray, pts: Long) {
            if (silent) return
            out.write(data)
            packets++
        }

        override fun finish(): Boolean {
            out.flush()
            return finishes
        }
    }

    // ---- where a part goes ---------------------------------------------------

    private val dir = File(context.cacheDir, "saved").apply { deleteRecursively(); mkdirs() }
    val opened: MutableList<String> = CopyOnWriteArrayList()
    val published: MutableList<String> = CopyOnWriteArrayList()
    val abandoned: MutableList<String> = CopyOnWriteArrayList()
    @Volatile var nowhere = false

    /** Names whose file will not publish. */
    @Volatile var unpublishable = setOf<String>()

    /** Names whose file cannot be written into once opened. */
    @Volatile var unwritable = setOf<String>()

    /** What the storage makes of a name it is given. */
    @Volatile var madeAs: (String) -> String = { it }
    val descriptors: MutableMap<String, FileDescriptor> = ConcurrentHashMap()

    fun file(name: String) = File(dir, name)

    private fun open(name: String): RecordingStore.Target? {
        if (nowhere) return null
        opened += name
        val file = file(name)
        val pfd = ParcelFileDescriptor.open(
            file,
            ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE,
        )
        descriptors[name] = pfd.fileDescriptor
        if (name in unwritable) pfd.close()
        return RecordingStore.Target(
            madeAs(name), pfd, Uri.fromFile(file), file.path,
            onFinish = {
                if (name in unpublishable) throw IOException("not published")
                published += name
            },
            onAbandon = {
                abandoned += name
                file.delete()
            },
        )
    }

    // ---- in and out ----------------------------------------------------------

    private val before =
        Seams(RecordingSaver.daemon, RecordingSaver.sinks, RecordingSaver.targets, RecordingSaver.clock, RecordingSaver.io)

    private class Seams(
        val daemon: RecordingSaver.DaemonFiles,
        val sinks: (FileDescriptor, ByteArray) -> OggSink,
        val targets: (Context, String) -> RecordingStore.Target?,
        val clock: () -> Long,
        val io: CoroutineDispatcher,
    )

    fun install(now: Long) {
        RecordingSaver.daemon = daemon
        RecordingSaver.sinks = { fd, _ ->
            if (writerFails) throw IOException("no muxer")
            Sink(fd).also { sinks += it }
        }
        RecordingSaver.targets = { _, name -> open(name) }
        RecordingSaver.clock = { now }
        RecordingSaver.io = Dispatchers.Unconfined
    }

    fun restore() {
        RecordingSaver.daemon = before.daemon
        RecordingSaver.sinks = before.sinks
        RecordingSaver.targets = before.targets
        RecordingSaver.clock = before.clock
        RecordingSaver.io = before.io
        release()
    }

    companion object {
        /** An OpusHead, as the recorder's config packet carries one. */
        val OPUS_HEAD = byteArrayOf(
            0x4f, 0x70, 0x75, 0x73, 0x48, 0x65, 0x61, 0x64, 1, 1, 0x38, 0x01, 0x80.toByte(), 0xbb.toByte(), 0, 0, 0, 0, 0,
        )
        private const val CONFIG = 1L shl 62

        /** Packet [i]'s bytes, so a file's content reads back as the packets
         *  it got: a TOC byte as the recorder's encoder writes it (CELT 20 ms
         *  stereo, one frame - an Opus packet by RFC 6716, which the saver
         *  holds them to: OpusPackets.problem), then [i] in two bytes. */
        fun payload(i: Int) = byteArrayOf(0xFC.toByte(), (i shr 8).toByte(), i.toByte())

        /**
         * A recording as the recorder streams it (AudioStream): the codec id,
         * the config packet unless [config] is false, then [packets] packets
         * stamped [ptsUs], 20 ms apart unless told otherwise, then [tail].
         */
        fun stream(
            packets: Int,
            config: Boolean = true,
            codec: String = "opus",
            ptsUs: (Int) -> Long = { it * 20_000L },
            tail: DataOutputStream.() -> Unit = {},
        ): ByteArray {
            val buf = ByteArrayOutputStream()
            DataOutputStream(buf).apply {
                write(codec.toByteArray(Charsets.US_ASCII))
                if (config) {
                    writeLong(CONFIG); writeInt(OPUS_HEAD.size); write(OPUS_HEAD)
                }
                for (i in 0 until packets) {
                    val data = payload(i)
                    writeLong(ptsUs(i)); writeInt(data.size); write(data)
                }
                tail()
                flush()
            }
            return buf.toByteArray()
        }

        /** The bytes a part holding packets [range] was written with. */
        fun content(range: IntRange): ByteArray = range.fold(ByteArray(0)) { acc, i -> acc + payload(i) }

        /** A config packet in the middle of the stream. */
        fun DataOutputStream.configPacket() {
            writeLong(CONFIG); writeInt(OPUS_HEAD.size); write(OPUS_HEAD)
        }

        /** A packet length no recorder writes: the stream out of step. */
        fun DataOutputStream.outOfStep() {
            writeLong(0); writeInt(Int.MAX_VALUE)
        }
    }
}

/**
 * The contacts provider for Robolectric, which has none: a number is a
 * contact's when [known] has it, and in no contact otherwise - an answer,
 * not the failed lookup no provider gives.
 */
class FakeContacts : ContentProvider() {

    val known = mutableMapOf<String, Pair<Long, String>>()

    /** How many times it was asked. */
    var asked = 0
        private set

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val columns = projection ?: arrayOf(
            ContactsContract.PhoneLookup.DISPLAY_NAME, ContactsContract.PhoneLookup.PHOTO_URI,
            ContactsContract.PhoneLookup.STARRED, ContactsContract.PhoneLookup._ID,
        )
        val cursor = MatrixCursor(columns)
        asked++
        known[uri.lastPathSegment]?.let { (id, name) ->
            cursor.addRow(
                columns.map<String, Any?> {
                    when (it) {
                        ContactsContract.PhoneLookup.DISPLAY_NAME -> name
                        ContactsContract.PhoneLookup.STARRED -> 0
                        ContactsContract.PhoneLookup._ID -> id
                        else -> null
                    }
                }.toTypedArray(),
            )
        }
        return cursor
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        fun install(): FakeContacts =
            Robolectric.setupContentProvider(FakeContacts::class.java, ContactsContract.AUTHORITY)
    }
}
