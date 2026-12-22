package com.jemcik.jemrec.answering

import android.content.ContentProvider
import android.content.ContentValues
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A picked file that never gets as far as a sound: what each failure of it is
 * called, and that no copy of it stays. What does decode is Android's decoder's,
 * so the emulator check's (greeting_file): Robolectric has none.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class GreetingFileTest {

    private val context = RuntimeEnvironment.getApplication()

    /** The file handed over, as a documents app hands it. */
    class Documents : ContentProvider() {
        companion object {
            const val AUTHORITY = "com.jemcik.test.greeting"
            val uri: Uri = Uri.parse("content://$AUTHORITY/greeting.mp3")
            var open: () -> AssetFileDescriptor? = { null }
        }

        override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? = open()
        override fun onCreate() = true
        override fun getType(uri: Uri) = "audio/mpeg"
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<out String>?) = 0
    }

    private fun read(timeoutMs: Long = GreetingFile.TIMEOUT_MS, open: () -> AssetFileDescriptor?): GreetingFile.Read {
        Robolectric.setupContentProvider(Documents::class.java, Documents.AUTHORITY)
        Documents.open = open
        return runBlocking { GreetingFile.read(context, Documents.uri, timeoutMs) }
    }

    private fun copies() = context.cacheDir.listFiles().orEmpty().filter { it.name.startsWith("greeting") }

    private fun handed(content: ByteArray, length: Long = content.size.toLong()): AssetFileDescriptor {
        val f = File.createTempFile("handed", null).apply { writeBytes(content); deleteOnExit() }
        return AssetFileDescriptor(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY), 0, length)
    }

    @Test fun aFileThatDoesNotDecodeIsNoSound() {
        assertEquals(GreetingFile.Read.NotAudio, read { handed("a letter, not a sound".toByteArray()) })
        assertEquals(emptyList<File>(), copies())
    }

    @Test fun aFileGoneSinceIsUnreadable() {
        assertEquals(GreetingFile.Read.Unreadable, read { throw FileNotFoundException("gone") })
        assertEquals(GreetingFile.Read.Unreadable, read { throw SecurityException("no longer yours") })
        assertEquals(GreetingFile.Read.Unreadable, read { null })
        assertEquals(emptyList<File>(), copies())
    }

    /** Said too big by its own length: not a byte of it is copied. */
    @Test fun aFileThatSaysItIsHugeIsNotCopied() {
        assertEquals(GreetingFile.Read.TooBig, read { handed(ByteArray(10), length = GreetingFile.MAX_BYTES + 1) })
        assertEquals(emptyList<File>(), copies())
    }

    /** Of no known length - a stream from a cloud: stopped at the most. */
    @Test fun aHugeFileOfNoKnownLengthIsStoppedAtTheMost() {
        val huge = File.createTempFile("huge", null).apply { deleteOnExit() }
        java.io.RandomAccessFile(huge, "rw").use { it.setLength(GreetingFile.MAX_BYTES + 200_000) }
        val read = read {
            AssetFileDescriptor(
                ParcelFileDescriptor.open(huge, ParcelFileDescriptor.MODE_READ_ONLY), 0, AssetFileDescriptor.UNKNOWN_LENGTH,
            )
        }
        assertEquals(GreetingFile.Read.TooBig, read)
        assertEquals(emptyList<File>(), copies())
    }

    /** A cloud that never hands it over: given up on, and the next file does
     *  not wait for it. */
    @Test fun aFileThatNeverComesIsGivenUpOn() {
        val never = CountDownLatch(1)
        try {
            val began = System.nanoTime()
            assertEquals(GreetingFile.Read.Unreadable, read(timeoutMs = 300) { never.await(20, TimeUnit.SECONDS); null })
            assertTrue((System.nanoTime() - began) / 1_000_000 < 5_000)
            assertEquals(GreetingFile.Read.NotAudio, read { handed(ByteArray(100)) })
        } finally {
            never.countDown()
        }
    }

    /** One that begins to come and then stalls, as a cloud's may - and the
     *  copy has no name in the cache while it is written, so a process ended
     *  under it leaves nothing of the user's file there. */
    @Test fun aFileThatStallsPartWayIsGivenUpOn() {
        // A pipe of the computer's own: Robolectric's is a file, which ends.
        val pipe = File(context.filesDir, "pipe")
        assertEquals(0, ProcessBuilder("mkfifo", pipe.path).start().waitFor())
        var seen: List<File>? = null
        val writer = kotlin.concurrent.thread {
            pipe.outputStream().use {
                it.write(ByteArray(1_000))
                Thread.sleep(200)
                seen = copies()
                Thread.sleep(1_300)
            }
        }
        val began = System.nanoTime()
        assertEquals(GreetingFile.Read.Unreadable,
            read(timeoutMs = 500) {
                AssetFileDescriptor(ParcelFileDescriptor.open(pipe, ParcelFileDescriptor.MODE_READ_ONLY), 0,
                    AssetFileDescriptor.UNKNOWN_LENGTH)
            })
        assertTrue((System.nanoTime() - began) / 1_000_000 < 5_000)
        writer.join()
        assertEquals("while it was read", emptyList<File>(), seen)
        assertEquals(GreetingFile.Read.NotAudio, read { handed(ByteArray(100)) })
    }

    /** The phone's storage full - here, a cache nothing can be written to. */
    @Test fun noRoomForTheCopyIsSaidAsThat() {
        val cache = context.cacheDir
        assertTrue(cache.setWritable(false))
        try {
            assertEquals(GreetingFile.Read.NoRoom, read { handed(ByteArray(100)) })
        } finally {
            cache.setWritable(true)
        }
    }
}
