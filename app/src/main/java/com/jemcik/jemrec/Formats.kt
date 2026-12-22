package com.jemcik.jemrec

import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

// Small formats the app writes in several places, each written once, so
// that a change made to one copy cannot miss the others. Pure: compiled and
// tested on its own in app/pure-tests.

/** [bytes] in lower-case hex, two digits each: a token, a ticket, the start
 *  of a hash. */
internal fun hex(bytes: Iterable<Byte>): String = bytes.joinToString("") { "%02x".format(it) }

internal fun hex(bytes: ByteArray): String = hex(bytes.asIterable())

/** The first eight hex digits of [input]'s SHA-256: how a file here is told
 *  from the recorder's - its jar, the greeting. The recorder works out the
 *  same (Checks.sumOf). */
internal fun sumOf(input: InputStream): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buf = ByteArray(8192)
    while (true) {
        val n = input.read(buf)
        if (n < 0) break
        digest.update(buf, 0, n)
    }
    return hex(digest.digest().take(4))
}

/**
 * "3:21": whole minutes, then the seconds in two digits; an hour is "60:00".
 * In Latin digits in any language, as every time the app draws (Locale.US):
 * the phone's own would be Arabic-Indic in Arabic or Persian, which the
 * looks' fonts do not have. What comes before - "45 s" under a minute,
 * "--:--" for a length not known - is each caller's.
 */
internal fun minutesSeconds(totalSeconds: Long): String =
    "%d:%02d".format(Locale.US, totalSeconds / 60, totalSeconds % 60)
