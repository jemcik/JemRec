package com.jemcik.jemrec.system

import android.system.ErrnoException
import android.system.OsConstants
import android.util.Log
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Every connection the app opens with a time limit to a port of the phone
 * itself (127.0.0.1) goes through [connect]: the recorder's commands, the
 * look for a recorder on its port, the checks for adbd.
 *
 * WHY: a connect with a time limit can fail with EAGAIN though the kernel
 * goes on to connect. Android's IoBridge makes the socket non-blocking for a
 * timed connect and throws on anything but EINPROGRESS (connectErrno,
 * android12-release), and the socket is closed. The EAGAIN is not the
 * kernel's answer: Linux answers a non-blocking connect it goes on with by
 * EINPROGRESS (connect(2)); which layer on the way up to Java puts EAGAIN
 * there was not traced. On the Android 12 AVD,
 * 2026-12-02, a probe of 150 recorder starts saw 4, each within a second of
 * a start: three reached the recorder and closed before their first byte,
 * one found nothing listening. In the emulator checks' runs such closes sat
 * in the slot of a push the app never knew it had lost - once the Off,
 * which left the recorder recording with JemRec off until the next push.
 * The run after this fix saw one more on the Android 15 AVD: a check for
 * adbd on its Wireless debugging port seconds after adbd's restart, found
 * on the next try. The runs before could not say: every such failure was
 * dropped unsaid. EAGAIN says nothing about the port, so it is tried again
 * on a fresh
 * socket, as other software does with connect's EAGAIN (golang-nuts, "epoll
 * bug with connect": call connect again). Any other failure is the caller's,
 * as before: a refused port, a time limit, a failure after connecting.
 */
internal object LoopbackSocket {
    private const val TAG = "JemRec"

    const val HOST = "127.0.0.1"

    /** Each EAGAIN came alone in the probe; three tries cost a few ms. */
    const val TRIES = 3

    /**
     * A socket connected to 127.0.0.1:[port] within [timeoutMs] a try, or
     * the last failure thrown. [connect] is for the tests: Java's loopback
     * never says EAGAIN.
     */
    fun connect(
        port: Int,
        timeoutMs: Int,
        connect: (Socket, InetSocketAddress, Int) -> Unit = { socket, address, ms -> socket.connect(address, ms) },
    ): Socket {
        var tries = 0
        while (true) {
            tries++
            val socket = Socket()
            try {
                connect(socket, InetSocketAddress(HOST, port), timeoutMs)
                return socket
            } catch (failure: Exception) {
                val _ = runCatching { socket.close() }
                if (!isEagain(failure) || tries >= TRIES) throw failure
                Log.i(TAG, "loopback: connect to port $port said EAGAIN, trying again ($tries of $TRIES)")
            }
        }
    }

    /** Whether [failure] is a connect that said EAGAIN, anywhere in its
     *  causes: connect(2)'s own - the one seen, "connect failed: EAGAIN". One
     *  found after the poll is IoBridge's ErrnoException("isConnected", ...)
     *  (android12-release and main): that connect itself failed, a case
     *  never seen - only the one measured is tried again (review round 3,
     *  2026-12-02). Its
     *  name is in the message only - "<name> failed: ..." (ErrnoException,
     *  android12-release and main); the field is hidden from apps - so only
     *  "isConnected" is left out: a message not read, or worded otherwise
     *  some day, is still tried again, as the lost push needs. OsConstants is
     *  read only for an errno: a plain JVM test of a caller
     *  (AdbTransport.againAfter) has none to read. */
    fun isEagain(failure: Throwable?): Boolean =
        generateSequence(failure) { it.cause?.takeIf { cause -> cause !== it } }.any {
            it is ConnectException && (it.cause as? ErrnoException)?.let { e ->
                e.errno == OsConstants.EAGAIN &&
                    runCatching { e.message }.getOrNull()?.startsWith("isConnected ") != true
            } == true
        }
}
