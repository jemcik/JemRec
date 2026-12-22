package com.jemcik.jemrec.answering

import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import android.util.Log
import com.jemcik.jemrec.audio.PcmDecoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile

/**
 * A greeting from an audio file the user picked, instead of a take
 * (discussions #146 and #187): the file copied, decoded with Android's own
 * decoder ([PcmDecoder]) and made into the sound a take becomes ([FileSound],
 * [Greeting.ofFile]). The recorder is given the same thing either way.
 *
 * COPIED FIRST, as CallVault imports a file: what the picker hands over may be
 * in a cloud, or a stream that cannot be wound back, which a decoder has to.
 * And what decides is whether it decodes, not its name or its type, which are
 * the file's own claims.
 */
object GreetingFile {

    /** What came of a file: [Made] - a greeting, or a sound that is none -
     *  or why nothing could be made of it. */
    sealed interface Read {
        data class Made(val take: Greeting.Take) : Read

        /** Not one this phone can decode to its end, or with no sound track. */
        data object NotAudio : Read
        data object TooBig : Read

        /** Could not be opened or read to its end, or not in time. */
        data object Unreadable : Read
        data object NoRoom : Read
    }

    /** Thirty seconds of the largest there is, 192 kHz stereo in 32 bits, are
     *  46 MB. */
    const val MAX_BYTES = 50_000_000L

    /** The longest file gathered: twice a greeting, so that one with silence
     *  at its ends, which is trimmed, still fits. */
    private const val MAX_SECONDS = 2 * Greeting.MAX_SECONDS

    /** For all of it: a file on the phone takes a second or two, and one in a
     *  cloud may never come. */
    const val TIMEOUT_MS = 30_000L

    private const val TAG = "JemRec"

    /** The reading outlives a wait given up on: a provider that does not
     *  answer cannot be interrupted, only left. */
    private val reading = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The picker's types: Ogg files are audio/ogg to Android, and
     *  application/ogg to some of the apps that hand files over. */
    val TYPES = arrayOf("audio/*", "application/ogg")

    suspend fun read(context: Context, uri: Uri, timeoutMs: Long = TIMEOUT_MS): Read {
        val given = CancellationSignal()
        val work = reading.async { read(context, uri, given) }
        return withTimeoutOrNull(timeoutMs) { work.await() } ?: Read.Unreadable.also {
            Log.w(TAG, "answer: the greeting's file was not read in ${timeoutMs / 1000} s")
            given.cancel()
        }
    }

    private fun read(context: Context, uri: Uri, given: CancellationSignal): Read {
        // Its name taken off it at once: whenever this ends, the process ended
        // under it included, nothing of the user's file stays in the cache.
        val copy = try {
            val file = File.createTempFile("greeting", null, context.cacheDir)
            try {
                RandomAccessFile(file, "rw")
            } finally {
                file.delete()
            }
        } catch (_: IOException) {
            return Read.NoRoom
        }
        copy.use {
            copy(context, uri, copy, given)?.let { return it }
            return decoded(copy, given)
        }
    }

    private fun decoded(copy: RandomAccessFile, given: CancellationSignal): Read = try {
        val sound = FileSound(Greeting.RATE, MAX_SECONDS)
        val whole = PcmDecoder.decode(
            from = { it.setDataSource(copy.fd, 0, copy.length()) },
            onFormat = sound::format,
            onPcm = { pcm, _ -> sound.take(pcm) },
            goOn = { !given.isCanceled },
        )
        when {
            sound.tooLong -> Read.Made(Greeting.Take.TooLong)
            // A decoder that stopped answering part-way. A file that is itself
            // cut short - a download broken off - cannot be told: Android's
            // extractor says the end for that too, and the length a file claims
            // is a guess for some (an MP3 of a varying rate). What there is of
            // it is the greeting, its seconds on the row.
            !whole -> Read.NotAudio.also { Log.w(TAG, "answer: the decoder gave no end of the greeting's file") }
            else -> Read.Made(Greeting.ofFile(sound.samples()))
        }
    } catch (e: Exception) {
        // Whatever Android throws for a file it cannot decode, and what
        // FileSound does for one it cannot take.
        Log.w(TAG, "answer: the greeting's file would not decode: $e")
        Read.NotAudio
    }

    /** [uri] copied to [to]; null once it is, or why not. */
    private fun copy(context: Context, uri: Uri, to: RandomAccessFile, given: CancellationSignal): Read? {
        val from = try {
            context.contentResolver.openAssetFileDescriptor(uri, "r", given) ?: return Read.Unreadable
        } catch (e: Exception) {
            // Gone, or a provider's own trouble: any exception it likes, whose
            // words may hold the file's name - its kind alone is logged.
            Log.w(TAG, "answer: the greeting's file would not open: ${e.javaClass.simpleName}")
            return Read.Unreadable
        }
        from.use {
            if (it.length > MAX_BYTES) return Read.TooBig
            // Given up on: closed under a read that waits for a cloud.
            given.setOnCancelListener { runCatching { it.close() } }
            val stream = runCatching { it.createInputStream() }.getOrNull() ?: return Read.Unreadable
            return copy(stream, to)
        }
    }

    /** [from] copied to [to], and which end failed, if one did. */
    private fun copy(from: InputStream, to: RandomAccessFile): Read? {
        val block = ByteArray(64 * 1024)
        var copied = 0L
        while (true) {
            val n = try {
                from.read(block)
            } catch (e: IOException) {
                Log.w(TAG, "answer: the greeting's file broke off after $copied bytes: ${e.javaClass.simpleName}")
                return Read.Unreadable
            }
            if (n < 0) return null
            copied += n
            if (copied > MAX_BYTES) return Read.TooBig
            try {
                to.write(block, 0, n)
            } catch (_: IOException) {
                return Read.NoRoom
            }
        }
    }
}
