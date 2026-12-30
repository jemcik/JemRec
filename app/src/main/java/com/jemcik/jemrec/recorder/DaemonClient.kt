package com.jemcik.jemrec.recorder

import com.jemcik.jemrec.audio.AudioStream
import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.answering.AnsweringMachine
import com.jemcik.jemrec.answering.Greeting
import com.jemcik.jemrec.calls.CallTracking
import com.jemcik.jemrec.calls.CoverageHistory
import com.jemcik.jemrec.calls.VoipApps
import com.jemcik.jemrec.capture.PhoneCallsSetting
import com.jemcik.jemrec.capture.RecordingMode
import com.jemcik.jemrec.hex
import com.jemcik.jemrec.recordings.MonoCallsSetting
import com.jemcik.jemrec.recordings.QualitySetting
import com.jemcik.jemrec.system.LoopbackSocket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The app's side of the recorder's protocol: the handshake every command is
 * proved with, each command and the reading of its reply, and the token they
 * share. Over loopback, port 28472 - no ADB, no Wi-Fi (CaptureDaemon says
 * why). Whether a recorder is up, and starting one, is DaemonLauncher's.
 */
object DaemonClient {

    private const val TAG = "JemRec"

    private const val KEY_TOKEN = "daemon_token"

    // Sized as the launcher's PING_ATTEMPTS: for a throttled CPU.
    internal const val PING_CONNECT_MS = 3_000
    internal const val PING_READ_MS = 3_000
    private const val PORT_PROBE_MS = 200

    const val PORT = 28472

    /**
     * THE PROTOCOL THIS APP SPEAKS, AND WHY THERE IS A VERSION.
     *
     * Port 28472 is a plain TCP port on loopback, and loopback is shared by
     * every process on the phone. The first protocol took a bare command byte,
     * so any app could fetch a finished recording, delete one, open a live
     * capture of the call in progress, or stop the daemon. Version 2 proves
     * both ends know this app's token before a command is accepted - see
     * open() for the exchange, and Main.java for the same story from the
     * daemon's side.
     *
     * A bare ping still needs no handshake and answers "PONG <version>" (a
     * version-1 daemon answers a bare "PONG"). That is how an out-of-date
     * daemon is told apart from a current one, so ensureRunning() can replace
     * it - it cannot be spoken to otherwise.
     */
    internal const val PROTOCOL_VERSION = 2
    private const val LEGACY_PROTOCOL_VERSION = 1

    /** First byte of every connection: a bare ping, or the handshake. */
    private const val COMMAND_PING = 'P'.code.toByte()
    private const val COMMAND_HELLO = 'A'.code.toByte()

    /** The command byte that follows a successful handshake. See Commands.run(). */
    private const val COMMAND_RECORD = 'R'.code.toByte()
    private const val COMMAND_QUIT = 'Q'.code.toByte()
    private const val COMMAND_FETCH = 'F'.code.toByte()
    private const val COMMAND_DELETE = 'D'.code.toByte()
    private const val COMMAND_SET_ENABLED = 'E'.code.toByte()
    private const val COMMAND_LIST = 'L'.code.toByte()
    private const val COMMAND_START = 'S'.code.toByte()
    private const val COMMAND_WATCH = 'W'.code.toByte()
    /** The recorder's account of the last call it recorded - see the
     *  daemon's CallReport. A daemon older than this hangs up on it. */
    private const val COMMAND_REPORT = 'C'.code.toByte()
    /** The messenger apps whose calls to record - see VoipApps and the
     *  daemon's Voip. A daemon older than this hangs up on it. */
    private const val COMMAND_SET_VOIP = 'V'.code.toByte()
    /** Exact call tracking on or off (CallTracking): the daemon allows or
     *  withdraws MANAGE_ONGOING_CALLS for this app's uid. */
    private const val COMMAND_SET_TRACKING = 'T'.code.toByte()
    /** Apps' own calls as CallTracker sees them (AppCalls, 1.13.5): how many
     *  in front, how many ringing, how many in all. Lower case: every capital
     *  is taken. */
    private const val COMMAND_APP_CALLS = 'a'.code.toByte()
    /** How many bits a second the next recording is given (QualitySetting):
     *  a name frame, "32000". A daemon older than 1.2 hangs up on it. */
    private const val COMMAND_SET_QUALITY = 'Z'.code.toByte()
    /** Lower case: every capital letter is taken (the recorder's Wire). */
    private const val COMMAND_SET_CALL_FORM = 'f'.code.toByte()
    /** Leave out the phone call ringing or being dialled - the rules said so
     *  before it was recorded (CallTracker). 1 skips, 0 takes it back. */
    private const val COMMAND_SKIP = 'K'.code.toByte()

    /** The answering machine: its settings, the go-ahead for a ringing call,
     *  Talk to them / Hang up, the greeting, and the diagnostics. See Main in
     *  the daemon for each. */
    private const val COMMAND_ANSWER_SETTINGS = 'N'.code.toByte()
    private const val COMMAND_GO_AHEAD = 'Y'.code.toByte()
    private const val COMMAND_HANDOVER = 'H'.code.toByte()
    private const val COMMAND_GREETING = 'G'.code.toByte()
    private const val COMMAND_DIAGNOSE = 'X'.code.toByte()

    /** Switch Wireless and USB debugging off and go - "Turn all debugging
     *  off" (DebugSwitchesOff). 1 goes, 0 calls off a go still waiting. */
    private const val COMMAND_DEBUGGING_OFF = 'O'.code.toByte()

    /** Notification access for this app's listener, granted by the recorder
     *  (Setup.grantNotificationAccess). A recorder before 0.31 hangs up on it. */
    private const val COMMAND_ALLOW_LISTENER = 'B'.code.toByte()

    /** Android's pairing timeout off, or put back, by the recorder (KeepPaired).
     *  A recorder before 1.1 hangs up on it. */
    private const val COMMAND_KEEP_PAIRED = 'J'.code.toByte()

    /** Wireless debugging off after a start, by the recorder
     *  (Revive.askWirelessOff). A recorder before 1.5 hangs up on it. */
    private const val COMMAND_WIRELESS_OFF = 'I'.code.toByte()

    /** Developer options as the recorder reads them (protocol.txt, d). A
     *  recorder before 1.29.4 hangs up on it. */
    private const val COMMAND_DEVELOPER_OPTIONS = 'd'.code.toByte()

    /** Developer options' Default USB configuration, read or set to none by
     *  the recorder (protocol.txt, U). A recorder before 1.7 hangs up on it. */
    private const val COMMAND_USB_DEFAULT = 'U'.code.toByte()

    /** "Display over other apps", allowed or taken back by the recorder
     *  (protocol.txt, M). A recorder before 1.8 hangs up on it. */
    private const val COMMAND_SET_OVERLAY = 'M'.code.toByte()

    private const val NONCE_BYTES = 16
    private const val MAC_BYTES = 32
    private const val MAC_ALGORITHM = "HmacSHA256"
    private val DAEMON_LABEL = "jemrec-daemon".toByteArray()
    private val CLIENT_LABEL = "jemrec-client".toByteArray()
    private val EMPTY = ByteArray(0)
    private val random = SecureRandom()

    /**
     * The commands sent on a timer, whose failure after connecting is said
     * once a minute each: AppCalls pushes a picture ('a') each second of a
     * call and pings ('P') each second until a recorder answers, and
     * DaemonLauncher's start pings every 250 ms until one does. A port holder that fails every handshake -
     * an old recorder's token after Clear data - said one line a second for
     * the whole call (review round 3, 2026-12-02). The next line said counts
     * the ones held back, as the recorder's own refusals do. Every other
     * command's failure is said each time: a line held back there could be
     * the Off's, all the app says of a lost Off (the review of the round's
     * fixes, 2026-12-02).
     */
    private val SAID_ONCE_A_MINUTE = setOf(COMMAND_APP_CALLS, COMMAND_PING)
    internal const val FAILURE_SAID_EVERY_MS = 60_000L

    /** A timer command's last failure line: when, and how many held back since. */
    private class FailureSaid(val at: Long, val held: Int)
    private val failureSaid = java.util.concurrent.ConcurrentHashMap<Byte, FailureSaid>()

    /** For the tests: each starts with nothing said. */
    @VisibleForTesting
    internal fun forgetFailuresSaid() = failureSaid.clear()

    /** Says [line], a failure of [command] after connecting - for a timer
     *  command once a minute (SAID_ONCE_A_MINUTE). */
    private fun sayFailure(command: Byte, line: String) {
        if (command !in SAID_ONCE_A_MINUTE) {
            Log.w(TAG, line)
            return
        }
        val now = SystemClock.elapsedRealtime()
        var heldBefore = -1
        failureSaid.compute(command) { _, last ->
            if (last == null || now - last.at >= FAILURE_SAID_EVERY_MS) {
                heldBefore = last?.held ?: 0
                FailureSaid(now, 0)
            } else {
                FailureSaid(last.at, last.held + 1)
            }
        }
        when {
            heldBefore > 0 -> Log.w(TAG, "$line (and $heldBefore more since the last one said)")
            heldBefore == 0 -> Log.w(TAG, line)
        }
    }

    /** Header reads: the handshake, and the short replies most commands send. */
    private const val REPLY_MS = 3_000

    /** A fetch is a file copy off local disk. Thirty seconds without a byte
     *  means the daemon is gone, not slow. */
    private const val FETCH_READ_MS = 30_000

    /** The self-test reads a few packets of live audio; a capture that opens
     *  and then produces nothing must end in an error, not a stuck thread. */
    private const val LIVE_READ_MS = 10_000

    /** Recording policy pushed to the daemon (it cannot read the app's prefs). */
    const val MODE_OFF = 0
    const val MODE_AUTOMATIC = 1
    const val MODE_ON_DEMAND = 2
    /** The same two for messenger calls alone, phone calls switched off
     *  (PhoneCallsSetting; the recorder's CallDecisions.forCall). */
    const val MODE_AUTOMATIC_APPS = 3
    const val MODE_ON_DEMAND_APPS = 4

    /**
     * What a daemon answers a ping with: the protocol version it speaks and,
     * when it knows it, its build - the first eight hex digits of the SHA-256
     * of the jar it runs from. The version says whether we can talk to it;
     * the build says whether it is the code this APK carries.
     */
    internal data class Answer(
        val version: Int,
        val build: String?,
        /** Its fetches start with the file's length (the recorder's
         *  Wire.FETCH_LENGTH): one cut short is told from one finished. */
        val fetchLength: Boolean = false,
        /** Its LIST ends with how many it sent (Wire.LIST_END). */
        val listEnd: Boolean = false,
        /** It takes the call tracker's pictures of apps' calls
         *  (Wire.APP_CALLS, 1.13.5): an older recorder closes each with a
         *  warning. */
        val appCalls: Boolean = false,
    )

    /** The build a recorder says it runs when it cannot read its own jar
     *  (Main.jarBuild). */
    internal const val UNKNOWN_BUILD = "unknown"

    /** The recorder's word for fetches that start with their length. */
    private const val FETCH_LENGTH = "fetch-length"

    /** And for a LIST that ends with its count. */
    private const val LIST_END_WORD = "list-end"

    /** And for taking the call tracker's pictures. */
    private const val APP_CALLS_WORD = "app-calls"

    /** "PONG" (version 1), "PONG 2", "PONG 2 1a2b3c4d", "PONG 2 1a2b3c4d
     *  fetch-length list-end" - what the recorder does besides, by word,
     *  words not known passed over; a line not starting "PONG" is not an
     *  answer. */
    internal fun parsePong(line: String?): Answer? {
        if (line == null || !line.startsWith("PONG")) return null
        val rest = line.removePrefix("PONG")
        if (rest.isNotEmpty() && rest[0] != ' ') return null
        val parts = rest.trim().split(' ').filter { it.isNotEmpty() }
        return Answer(
            version = parts.getOrNull(0)?.toIntOrNull() ?: LEGACY_PROTOCOL_VERSION,
            build = parts.getOrNull(1),
            fetchLength = FETCH_LENGTH in parts.drop(2),
            listEnd = LIST_END_WORD in parts.drop(2),
            appCalls = APP_CALLS_WORD in parts.drop(2),
        )
    }

    /** An authenticated ping: an answer only from a daemon that knows our
     *  token, which by construction speaks the current protocol. */
    internal fun probe(context: Context): Answer? =
        try {
            open(context, COMMAND_PING, connectMs = PING_CONNECT_MS, readMs = PING_READ_MS).use { socket ->
                parsePong(socket.getInputStream().bufferedReader().readLine())
            }?.also { lastAnswer = it }
        } catch (_: Exception) {
            null
        }

    /**
     * What is on the port, without a handshake: whatever answers a bare ping,
     * or null if nothing does. For telling the log WHY a daemon is being
     * replaced, not for trusting it.
     */
    internal fun version(): Answer? =
        try {
            LoopbackSocket.connect(PORT, PING_CONNECT_MS).use { socket ->
                socket.soTimeout = PING_READ_MS
                socket.getOutputStream().apply { write(byteArrayOf(COMMAND_PING)); flush() }
                parsePong(socket.getInputStream().bufferedReader().readLine())
            }
        } catch (_: Exception) {
            null
        }

    /** Whether anything at all holds the port, answering or not. */
    internal fun portInUse(): Boolean =
        try {
            LoopbackSocket.connect(PORT, PORT_PROBE_MS).use { true }
        } catch (_: Exception) {
            false
        }

    /**
     * Open a connection, prove both ends know the token, and send one command.
     * The caller owns the socket and reads the reply.
     *
     *   app    -> 'A' + Nc                                  (16 random bytes)
     *   daemon -> Nd + HMAC(token, "jemrec-daemon" | Nc | Nd)
     *   app    -> HMAC(token, "jemrec-client" | Nc | Nd) + command [+ payload]
     *
     * THE DAEMON PROVES ITSELF FIRST. Any app can bind 28472 while the daemon
     * is down and answer connections in its place; a scheme that sent the
     * token as a password would hand it to whoever answered. Here nothing but
     * a nonce leaves this app until the far end has shown it knows the token,
     * and nothing sent afterwards can be replayed, because both nonces are
     * fresh per connection and the daemon chose one of them.
     *
     * A recorder that closes its end during the handshake arrives here as
     * an end of stream, and is said as one, as the recorder says the app's
     * (Handshake). The line used to guess "out of date?", for a version-1
     * recorder, which reads 'A' as an unknown command; on the 14 AVD
     * (2026-12-04) it was a recorder the check killed after it had read the
     * app's nonce.
     */
    private fun open(
        context: Context,
        command: Byte,
        payload: ByteArray = EMPTY,
        connectMs: Int = 1_500,
        readMs: Int = REPLY_MS,
    ): Socket {
        // A connect that fails is thrown unsaid: a recorder that was not there
        // is said by each caller in its own words.
        val socket = LoopbackSocket.connect(PORT, connectMs)
        var stage = "before its first byte"
        try {
            socket.soTimeout = REPLY_MS
            val key = token(context).toByteArray()
            val ours = ByteArray(NONCE_BYTES).also(random::nextBytes)
            val out = socket.getOutputStream()
            // In one write, as the command below.
            out.write(byteArrayOf(COMMAND_HELLO) + ours)
            out.flush()
            stage = "during the handshake"

            // Unbuffered on purpose: whatever the daemon sends after the
            // handshake belongs to the caller's reader, byte for byte.
            val input = DataInputStream(socket.getInputStream())
            val theirs = ByteArray(NONCE_BYTES)
            val proof = ByteArray(MAC_BYTES)
            try {
                input.readFully(theirs)
                input.readFully(proof)
            } catch (_: EOFException) {
                throw IOException("the recorder on port $PORT hung up during the handshake (end of stream)")
            }
            if (!MessageDigest.isEqual(proof, daemonProof(key, ours, theirs))) {
                throw SecurityException("whatever answers on port $PORT does not know this app's token")
            }

            stage = "sending the command"
            // In one write: the stream is unbuffered, and each write went out
            // on its own. JemRec stopped between two of them (a force-stop,
            // the 12 AVD, 2026-12-04) left the recorder a proof and no
            // command, and a command without its value byte reads that byte
            // as -1 - which Set tracking took for off, and Skip for a cancel,
            // until the recorder refused it (Wire.isOffOrOn).
            out.write(clientProof(key, ours, theirs) + command + payload)
            out.flush()
            socket.soTimeout = readMs
            return socket
        } catch (t: Throwable) {
            runCatching { socket.close() }
            // A recorder that took the connection and lost it was said
            // nowhere: every best-effort push drops its failure. Said here,
            // for every command - a timer's once a minute (sayFailure). (The
            // Android 12 pushes that the recorder saw close before their
            // first byte, 2026-12-02, were not this: their connect said
            // EAGAIN - LoopbackSocket.)
            sayFailure(command, "recorder: command '${command.toInt().toChar()}' failed after connecting, $stage: $t")
            throw t
        }
    }

    /** What the recorder sends to prove it knows the token, for this
     *  connection's two nonces ([ours], the app's, first). */
    internal fun daemonProof(key: ByteArray, ours: ByteArray, theirs: ByteArray): ByteArray =
        mac(key, DAEMON_LABEL, ours, theirs)

    /** What the app sends back to prove the same. */
    internal fun clientProof(key: ByteArray, ours: ByteArray, theirs: ByteArray): ByteArray =
        mac(key, CLIENT_LABEL, ours, theirs)

    private fun mac(key: ByteArray, label: ByteArray, a: ByteArray, b: ByteArray): ByteArray =
        Mac.getInstance(MAC_ALGORITHM).run {
            init(SecretKeySpec(key, MAC_ALGORITHM))
            update(label)
            update(a)
            doFinal(b)
        }

    /** Push the current recorder switch + automatic/on-demand choice to the
     *  daemon as its recording mode, and the messenger apps with it.
     *  Best-effort. */
    suspend fun pushMode(context: Context) {
        sendMode(context)
        setVoipApps(context)
        setTracking(context)
        setQuality(context)
        setCallForm(context)
        syncGreeting(context)
        setAnswering(context)
        // Keep JemRec paired, chosen while no recorder answered: setup asks
        // before pairing. Nothing is sent when nothing waits.
        KeepPaired.carryOut(context)
    }

    /** One command, one line back; null if the daemon could not be asked or
     *  hung up - an older one does, on a command it does not know. */
    private suspend fun ask(context: Context, command: Byte, payload: ByteArray, readMs: Int = 3_000): String? =
        withContext(Dispatchers.IO) {
            runCatching {
                open(context, command, payload, readMs = readMs).use { socket ->
                    socket.getInputStream().bufferedReader().readLine()?.trim()
                }
            }.getOrNull()
        }

    /**
     * Have the recorder switch Wireless and USB debugging off and go, or call
     * off a go still waiting (see DebugSwitchesOff). The recorder does it
     * rather than the app: it is never frozen, it waits out a call or a fetch
     * in progress, and it gives the microphone back first. Its answer
     * (OffReply), or null if no recorder answered, or one from before this
     * command.
     */
    suspend fun debuggingOff(context: Context, go: Boolean): OffReply? =
        parseOffReply(ask(context, COMMAND_DEBUGGING_OFF, byteArrayOf(if (go) 1 else 0), readMs = 2_000))

    /** What the recorder answers an off, or the call-off of one ([kind]),
     *  and the [line] it came as: printed as that, so a log says what the
     *  recorder said. */
    class OffReply(val kind: Kind, val line: String) {
        enum class Kind {
            /** Going now: it writes the switches off, and goes with them. */
            NOW,

            /** Once the call in progress has ended. */
            AFTER_CALL,

            /** A go still waiting, called off. */
            CANCELLED,

            /** A call-off that came while it was writing the switches. */
            TOO_LATE,

            /** An OFF this app does not know - a later recorder's. */
            OTHER,
        }

        override fun toString() = line
    }

    /** "OFF NOW", "OFF AFTER CALL", "OFF CANCELLED" or "OFF TOO LATE", as
     *  Commands.run() writes them; any other OFF is an answer of no kind
     *  known here, and anything else, or nothing, is none. */
    internal fun parseOffReply(line: String?): OffReply? {
        if (line == null || !line.startsWith("OFF")) return null
        val kind = when (line) {
            "OFF NOW" -> OffReply.Kind.NOW
            "OFF AFTER CALL" -> OffReply.Kind.AFTER_CALL
            "OFF CANCELLED" -> OffReply.Kind.CANCELLED
            "OFF TOO LATE" -> OffReply.Kind.TOO_LATE
            else -> OffReply.Kind.OTHER
        }
        return OffReply(kind, line)
    }

    /** The answering machine's settings, to the daemon. Best-effort, like the mode. */
    suspend fun setAnswering(context: Context): Boolean = settingSends.withLock {
        ask(context, COMMAND_ANSWER_SETTINGS, nameFrame(AnsweringMachine.wire(context)))
            ?.startsWith("ANSWER ") == true
    }

    /**
     * The other settings' sends - the answering machine, its greeting,
     * messenger apps, call tracking, quality, call form - one at a time, each
     * value read inside, as the mode's are ([modeSends]): a revive sending
     * one again (SettingsSync) read before the user's change could reach the
     * recorder after the change's own send, and leave the recorder on the old
     * value until the next revive - a messenger switched off still recorded
     * (1.14's review round 1, A L1). Apart from the mode's, so an Off never
     * waits behind a tracking send's 10 s; none of them sends another.
     */
    private val settingSends = Mutex()

    /** Answer the ringing call [delayMs] after it began to ring, or take the
     *  go-ahead back (negative). [rangAt] is when this app saw the ring, on
     *  SystemClock.elapsedRealtime - the daemon's clock too: it ignores a
     *  go-ahead for a ring that has ended since. With whether the greeting
     *  ends in the beep ([beep]). The daemon's state after, or null. */
    suspend fun goAhead(context: Context, delayMs: Int, rangAt: Long): String? =
        ask(
            context, COMMAND_GO_AHEAD,
            java.nio.ByteBuffer.allocate(13).putInt(delayMs).putLong(rangAt).put(beep(context)).array(),
            readMs = 1_500,
        )

    /**
     * Whether the greeting ends in the beep (AnsweringMachine.beep), as a
     * go-ahead and a test's arming end with it: said for each call, where a
     * fourth part of the machine's settings line would be read as "off" by a
     * recorder from before 1.22, which can run on for days off Wi-Fi after
     * an update. That one reads past this, and beeps.
     */
    private fun beep(context: Context): Byte = if (AnsweringMachine.beep(context)) 1 else 0

    /** During a message: Talk to them, or Hang up. */
    suspend fun handOver(context: Context, talk: Boolean): Boolean =
        ask(context, COMMAND_HANDOVER, byteArrayOf((if (talk) 'T' else 'H').code.toByte()), readMs = 1_500)
            ?.startsWith("HAND ") == true

    /** Which greeting the daemon has; null if it cannot say. */
    suspend fun greetingId(context: Context): Greeting.Id? =
        parseGreeting(ask(context, COMMAND_GREETING, byteArrayOf('Q'.code.toByte())))

    /** "GREETING 96000 1a2b3c4d", "GREETING 0" for none, and "GREETING 96000"
     *  from a recorder before 1.22. */
    internal fun parseGreeting(line: String?): Greeting.Id? {
        val words = line?.takeIf { it.startsWith("GREETING ") }?.trim()?.split(' ') ?: return null
        return Greeting.Id(words[1].toLongOrNull() ?: return null, words.getOrNull(2))
    }

    /** Start recording a greeting take from the microphone - the daemon's,
     *  not this app's, which holds no microphone permission. */
    suspend fun startTake(context: Context): TakeStart =
        parseTakeStart(ask(context, COMMAND_GREETING, byteArrayOf('R'.code.toByte())))

    /** How a take's start went. CALL: refused for a call up or being
     *  recorded (the recorder's SideCapture, 1.13.1); REFUSED: anything else -
     *  busy, no answer, a recorder too old to say. */
    enum class TakeStart { RECORDING, CALL, REFUSED }

    internal fun parseTakeStart(line: String?): TakeStart = when (line?.trim()) {
        "TAKE recording" -> TakeStart.RECORDING
        "TAKE call" -> TakeStart.CALL
        else -> TakeStart.REFUSED
    }

    /** Stop the take; its length in bytes, or null. */
    suspend fun stopTake(context: Context): Long? =
        ask(context, COMMAND_GREETING, byteArrayOf('S'.code.toByte()), readMs = 5_000)
            ?.takeIf { it.startsWith("TAKE ") }?.substringAfter(' ')?.toLongOrNull()

    /** The take just recorded, as raw PCM; null if there is none. */
    suspend fun fetchTake(context: Context): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            open(context, COMMAND_GREETING, byteArrayOf('T'.code.toByte()), readMs = 10_000).use { socket ->
                val input = DataInputStream(socket.getInputStream())
                val length = input.readInt()
                require(length in 0..4_000_000) { "implausible take of $length bytes" }
                ByteArray(length).also { input.readFully(it) }
            }
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    /** Make [pcm] the daemon's greeting: a take just saved as the app's
     *  greeting, so no older reading in [syncGreeting] lands after it. */
    suspend fun uploadGreeting(context: Context, pcm: ByteArray): Boolean = settingSends.withLock { upload(context, pcm) }

    private suspend fun upload(context: Context, pcm: ByteArray): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val payload = java.nio.ByteBuffer.allocate(5 + pcm.size)
                .put('P'.code.toByte()).putInt(pcm.size).put(pcm).array()
            open(context, COMMAND_GREETING, payload, readMs = 10_000).use { socket ->
                parseGreeting(socket.getInputStream().bufferedReader().readLine())?.same(Greeting.idOf(pcm)) == true
            }
        }.getOrDefault(false)
    }

    /**
     * The app's greeting is the master copy: the daemon is given it whenever
     * it lacks it or has another, and loses its own when the app has none.
     * The daemon's copy survives a restart of the daemon, but not every way
     * a daemon can be replaced, and a greeting that silently went missing
     * would turn the answering machine off without a word. True when the
     * recorder has the app's greeting, or none as the app has none.
     */
    suspend fun syncGreeting(context: Context): Boolean = settingSends.withLock {
        val there = greetingId(context) ?: return@withLock false
        // The screens' pushes come here on the main thread, and a look reads
        // the greeting whole.
        withContext(Dispatchers.IO) {
            when {
                Greeting.id(context).same(there) -> true
                // Read where it may be gone: deleted between the look and the
                // read, it threw, and nothing caught it.
                Greeting.present(context) ->
                    runCatching { Greeting.file(context).readBytes() }.getOrNull()?.let { upload(context, it) } ?: false
                else -> ask(context, COMMAND_GREETING, byteArrayOf('D'.code.toByte())) != null
            }
        }
    }

    /** "KEY=value" fields after a fixed head ("DIAG 1", "RESULT 1"). */
    internal fun fields(line: String?, head: String): Map<String, String>? {
        if (line == null || !line.startsWith("$head ")) return null
        return line.removePrefix("$head ").split(' ').filter { '=' in it }
            .associate { it.substringBefore('=') to it.substringAfter('=') }
    }

    /** The no-call checks; null if the daemon cannot run them. */
    suspend fun stageOne(context: Context): Map<String, String>? =
        fields(ask(context, COMMAND_DIAGNOSE, byteArrayOf('C'.code.toByte()), readMs = 15_000), "DIAG 1")

    /**
     * Arm a test call: the next incoming call within three minutes, or -
     * [number] given - one the daemon dials now. [arming] is this test's id:
     * a recorder from 0.31 on names it in each result ("arming=", see
     * testResult), so an arming it did not answer can be told from one that
     * took, and a result from another test's; an older recorder reads past
     * it. The recorder's answer; [TestArming.UNANSWERED] if the arming
     * reached it and no answer came; null if it never did, or for an answer
     * not known.
     */
    suspend fun armTest(context: Context, incoming: Boolean, number: String = "", arming: Long = 0): TestArming? =
        withContext(Dispatchers.IO) {
            val payload = byteArrayOf('A'.code.toByte(), if (incoming) 1 else 0) + nameFrame(number) +
                java.nio.ByteBuffer.allocate(9).putLong(arming).put(beep(context)).array()
            // A recorder before 0.31 starts an outgoing test's call before
            // it answers, with `am`, which it runs there with no time limit
            // (its wakes allow `am` ten seconds a try): a longer wait for
            // those. From 0.31 it answers first.
            val socket = runCatching {
                open(context, COMMAND_DIAGNOSE, payload, readMs = if (incoming) 5_000 else 15_000)
            }.getOrNull() ?: return@withContext null
            val line = try {
                runCatching { socket.getInputStream().bufferedReader().readLine()?.trim() }.getOrNull()
            } finally {
                runCatching { socket.close() }
            }
            if (line == null) TestArming.UNANSWERED else parseTestArming(line)
        }

    /** The recorder's answers to arming a test call, as it writes them; and
     *  [UNANSWERED], none written. */
    enum class TestArming(val line: String?) {
        ARMED("TEST armed"),
        BAD_NUMBER("TEST bad-number"),
        EMERGENCY("TEST emergency"),
        NO_GREETING("TEST no-greeting"),
        BUSY("TEST busy"),
        UNANSWERED(null),
    }

    internal fun parseTestArming(line: String?): TestArming? =
        line?.let { said -> TestArming.entries.firstOrNull { it.line == said } }

    /** What the last test call measured; null if the daemon cannot say. */
    suspend fun testResult(context: Context): Map<String, String>? =
        fields(ask(context, COMMAND_DIAGNOSE, byteArrayOf('R'.code.toByte())), "RESULT 1")

    /** The carrier's no-reply forwarding: "on 25 *1234", "off 0", "error ...";
     *  slow - the network is asked. */
    suspend fun forwarding(context: Context): String? =
        ask(context, COMMAND_DIAGNOSE, byteArrayOf('F'.code.toByte()), readMs = 60_000)
            ?.takeIf { it.startsWith("FWD ") }?.removePrefix("FWD ")

    /** Lengthen it to [seconds], keeping the carrier's voicemail number. */
    suspend fun setForwarding(context: Context, seconds: Int): String? =
        ask(context, COMMAND_DIAGNOSE, byteArrayOf('S'.code.toByte(), seconds.toByte()), readMs = 90_000)
            ?.takeIf { it.startsWith("FWD ") }?.removePrefix("FWD ")

    /** The phone's SIMs, as Telecom has them: the default one's id, and
     *  each one's id and label. The app cannot list them itself without a
     *  phone-state permission it does not hold. */
    data class Sims(val defaultId: String?, val all: List<Pair<String, String>>)

    suspend fun sims(context: Context): Sims? =
        parseSims(ask(context, COMMAND_DIAGNOSE, byteArrayOf('P'.code.toByte())))

    /** "SIMS default=<id> <id>|<label> ...", labels with '_' for spaces. */
    internal fun parseSims(line: String?): Sims? {
        if (line == null || !line.startsWith("SIMS")) return null
        val words = line.split(' ').drop(1)
        val default = words.firstOrNull { it.startsWith("default=") }?.substringAfter('=')?.ifEmpty { null }
        val all = words.filter { '|' in it }.map { it.substringBefore('|') to it.substringAfter('|').replace('_', ' ') }
        return Sims(default, all)
    }

    /** Apps' own calls, as CallTracker sees them, told to the recorder
     *  (AppCalls): in place of its read of Telecom's list. The three counts,
     *  then [madeAtMs] - SystemClock.elapsedRealtime, the recorder's clock
     *  too - eight bytes big-endian. Best effort: true taken, false refused
     *  - another reply - and null with no answer: no recorder up, as while
     *  one is started again mid-call (the 1.13.5 run, 2026-12-02), or a
     *  hang-up after the command. A recorder hangs up on it when it dies on
     *  it, or when it is too old for it (Commands) - and that one its pong
     *  has already told (takesAppCalls): AppCalls asks the pong again on a
     *  null, so an old one is still left alone and a dying one is told as
     *  soon as it is back (review round 3, 2026-12-02). */
    suspend fun appCalls(context: Context, inFront: Int, ringing: Int, total: Int, madeAtMs: Long): Boolean? =
        withContext(Dispatchers.IO) {
            val payload = java.nio.ByteBuffer.allocate(3 + 8)
            intArrayOf(inFront, ringing, total).forEach { payload.put(it.coerceIn(0, 127).toByte()) }
            payload.putLong(madeAtMs)
            val socket = runCatching { open(context, COMMAND_APP_CALLS, payload.array()) }.getOrNull()
                ?: return@withContext null
            socket.use {
                runCatching { it.getInputStream().bufferedReader().readLine() }
                    .getOrNull()
                    ?.startsWith("APPCALLS ")
            }
        }

    /** Whether the recorder now running takes apps' calls (its pong's
     *  APP_CALLS_WORD), asked by a ping; null with no recorder answering. */
    suspend fun takesAppCalls(context: Context): Boolean? = withContext(Dispatchers.IO) {
        probe(context)?.appCalls
    }

    /** Tell the daemon whether exact call tracking is on; it allows or
     *  withdraws the permission Telecom checks. Best-effort, like the mode. */
    suspend fun setTracking(context: Context): Boolean = settingSends.withLock { sendTracking(context) }

    private suspend fun sendTracking(context: Context): Boolean = withContext(Dispatchers.IO) {
        val on = CallTracking.enabled(context)
        runCatching {
            // Ten seconds: the daemon runs `cmd appops` for it, twice, and may
            // be running them for a heartbeat at the same moment (one at a
            // time, TRACKING_LOCK) - on a slow phone, past three.
            open(context, COMMAND_SET_TRACKING, byteArrayOf(if (on) 1 else 0), readMs = 10_000).use { socket ->
                socket.getInputStream().bufferedReader().readLine()?.startsWith("TRACK ") == true
            }
        }.getOrDefault(false)
    }

    /**
     * Notification access for this app's listener, granted by the recorder -
     * the shell, as an ADB session is, with no session. True or false as
     * the recorder read Android's list back afterwards; null with no answer:
     * no recorder, one before 0.31, which hangs up on the command, or one
     * that took longer than the wait.
     */
    suspend fun allowListener(context: Context): Boolean? = withContext(Dispatchers.IO) {
        runCatching {
            // Ten seconds: the grant, then Android's list read for up to two
            // (Listener), on a phone that may be slow.
            open(context, COMMAND_ALLOW_LISTENER, readMs = 10_000).use { socket ->
                parseListenerReply(socket.getInputStream().bufferedReader().readLine())
            }
        }.getOrNull()
    }

    /** The recorder's answer to COMMAND_ALLOW_LISTENER (protocol.txt, B):
     *  null for anything else, as no answer. */
    internal fun parseListenerReply(line: String?): Boolean? = when (line?.trim()) {
        "LISTENER ok" -> true
        "LISTENER failed" -> false
        else -> null
    }

    /**
     * Android's pairing timeout turned off ([keep]), or put back to what the
     * recorder found before it turned it off (the recorder's PairingTimeout):
     * true or false as the recorder read the setting back; null with no
     * answer - no recorder, one before 1.1, which hangs up on the command, or
     * one that took longer than the wait.
     */
    suspend fun keepPaired(context: Context, keep: Boolean): Boolean? = withContext(Dispatchers.IO) {
        runCatching {
            // Ten seconds: a read, a write and its read-back, each a `settings`
            // run of its own, on a phone that may be slow.
            open(context, COMMAND_KEEP_PAIRED, byteArrayOf(if (keep) 1 else 0), readMs = 10_000).use { socket ->
                parsePairingReply(socket.getInputStream().bufferedReader().readLine())
            }
        }.getOrNull()
    }

    /** The recorder's answer to COMMAND_KEEP_PAIRED (protocol.txt, J): null
     *  for anything else, as no answer. */
    internal fun parsePairingReply(line: String?): Boolean? = when (line?.trim()) {
        "PAIRING ok" -> true
        "PAIRING failed" -> false
        else -> null
    }

    /** What the recorder found and did when asked for Wireless debugging
     *  off (wirelessOff). */
    enum class WirelessOff {
        /** Written off, and read back off. */
        SWITCHED_OFF,

        /** Off already: nothing written. */
        ALREADY_OFF,

        /** USB debugging did not read on, so nothing was written: off then
         *  could stop adbd, and the recorder with it. */
        USB_OFF,

        /** Written, and it did not read back off: the shell refused. */
        REFUSED,

        /** Written, and its read-back could not be read (1.16.1): whether it
         *  went off is not known, as with no answer. */
        UNREAD,
    }

    /**
     * Have the recorder switch Wireless debugging off, once a start no
     * longer needs it (Revive.askWirelessOff). The recorder reads both
     * switches as the shell, true where Android hides them from this app,
     * and writes it off only while USB debugging reads on. Its answer, or
     * null with none: no recorder, one before 1.5, which hangs up on the
     * command, or one that took longer than the wait.
     */
    suspend fun wirelessOff(context: Context): WirelessOff? =
        // Ten seconds: two reads, a write and its read-back, each a
        // `settings` run of its own, on a phone that may be slow.
        parseWirelessOffReply(ask(context, COMMAND_WIRELESS_OFF, EMPTY, readMs = 10_000))

    /** The recorder's answer to COMMAND_WIRELESS_OFF (protocol.txt, I):
     *  null for anything else, as no answer. */
    internal fun parseWirelessOffReply(line: String?): WirelessOff? = when (line?.trim()) {
        "WIRELESS off" -> WirelessOff.SWITCHED_OFF
        "WIRELESS already-off" -> WirelessOff.ALREADY_OFF
        "WIRELESS usb-off" -> WirelessOff.USB_OFF
        "WIRELESS refused" -> WirelessOff.REFUSED
        "WIRELESS unread" -> WirelessOff.UNREAD
        else -> null
    }

    /**
     * Whether Developer options are on, as the recorder reads them: the
     * shell, told the truth where Android may hide them from this app
     * (GlobalSettings.mayHide). Null where that is not known: no recorder,
     * one before 1.29.4, one that could not read them, or none that answered
     * in five seconds - one `settings` run, on a phone that may be slow, with
     * the user waiting for an off.
     */
    suspend fun developerOptionsOn(context: Context): Boolean? =
        parseDeveloperOptionsReply(ask(context, COMMAND_DEVELOPER_OPTIONS, EMPTY, readMs = 5_000))

    /** The recorder's answer to COMMAND_DEVELOPER_OPTIONS (protocol.txt, d):
     *  null for anything else, "unread" among it, as no answer. */
    internal fun parseDeveloperOptionsReply(line: String?): Boolean? = when (line?.trim()) {
        "DEVOPTIONS on" -> true
        "DEVOPTIONS off" -> false
        else -> null
    }

    /** What the recorder said about Developer options' Default USB
     *  configuration (usbDefault, usbDefaultNone). */
    sealed interface UsbDefaultReply {
        /** The default, as UsbManager's bits: 0 for No data transfer, 4 for
         *  File transfer (MTP). Set to none already, nothing was written. */
        data class Default(val functions: Long) : UsbDefaultReply

        /** None is being written, after this answer: Android may restart
         *  adbd for it, and the recorder with it. */
        data object Setting : UsbDefaultReply

        /** A call up, a fetch under way, or any call Telecom holds - one
         *  ringing among them: nothing written. */
        data object Busy : UsbDefaultReply

        /** The recorder could not ask Android's USB service. */
        data object Unreadable : UsbDefaultReply
    }

    /**
     * The Default USB configuration, read by the recorder as the shell
     * (MANAGE_USB): an app cannot read it. Null with no answer - no
     * recorder, or one before 1.7, which hangs up on the command.
     */
    suspend fun usbDefault(context: Context): UsbDefaultReply? =
        parseUsbDefaultReply(ask(context, COMMAND_USB_DEFAULT, byteArrayOf(0)))

    /**
     * The Default USB configuration set to No data transfer by the recorder,
     * unless a call is up or ringing, a fetch is under way, or it is none
     * already. Setting
     * means the recorder writes it after answering, and may be ended by
     * Android for it a moment later (the recorder's UsbDefault). Null with
     * no answer, as usbDefault.
     */
    suspend fun usbDefaultNone(context: Context): UsbDefaultReply? =
        parseUsbDefaultReply(ask(context, COMMAND_USB_DEFAULT, byteArrayOf(1)))

    /** The recorder's answer to COMMAND_USB_DEFAULT (protocol.txt, U): null
     *  for anything else, as no answer. */
    internal fun parseUsbDefaultReply(line: String?): UsbDefaultReply? {
        val reply = line?.trim() ?: return null
        return when {
            reply == "USB setting" -> UsbDefaultReply.Setting
            reply == "USB busy" -> UsbDefaultReply.Busy
            reply == "USB unreadable" -> UsbDefaultReply.Unreadable
            reply.startsWith("USB default ") ->
                reply.removePrefix("USB default ").toLongOrNull()?.takeIf { it >= 0 }?.let { UsbDefaultReply.Default(it) }
            else -> null
        }
    }

    /**
     * "Display over other apps" allowed for JemRec, or taken back, by the
     * recorder, as the shell: true or false as it read Android's app op
     * afterwards; null with no answer - no recorder, or one before 1.8, which
     * hangs up on the command.
     */
    suspend fun setOverlay(context: Context, allow: Boolean): Boolean? =
        // Ten seconds: a write and its read-back, each an `appops` run of its
        // own, on a phone that may be slow.
        parseOverlayReply(ask(context, COMMAND_SET_OVERLAY, byteArrayOf(if (allow) 1 else 0), readMs = 10_000))

    /** The recorder's answer to COMMAND_SET_OVERLAY (protocol.txt, M): null
     *  for anything else, as no answer. */
    internal fun parseOverlayReply(line: String?): Boolean? = when (line?.trim()) {
        "OVERLAY ok" -> true
        "OVERLAY failed" -> false
        else -> null
    }

    /**
     * Tell the daemon the rate to record the next call at (QualitySetting).
     * Best-effort, like the mode: one too old to know the command hangs up,
     * records at 128 kbps as it always did, and is replaced at the next revive
     * because its build no longer matches this app's.
     */
    suspend fun setQuality(context: Context): Boolean = settingSends.withLock { sendQuality(context) }

    private suspend fun sendQuality(context: Context): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            open(context, COMMAND_SET_QUALITY, nameFrame(QualitySetting.wire(context)), readMs = 1_500).use { socket ->
                val reply = socket.getInputStream().bufferedReader().readLine()
                Log.i(TAG, "quality: daemon says $reply")
                reply?.startsWith("QUALITY ") == true
            }
        }.getOrDefault(false)
    }

    /**
     * Tell the daemon how to ask for the next phone call's sound, stereo or
     * mono (MonoCallsSetting). Best-effort, like the quality: one too old to
     * know the command hangs up, records in stereo as it always did, and is
     * replaced at the next revive because its build no longer matches this
     * app's.
     */
    suspend fun setCallForm(context: Context): Boolean = settingSends.withLock { sendCallForm(context) }

    private suspend fun sendCallForm(context: Context): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            open(context, COMMAND_SET_CALL_FORM, nameFrame(MonoCallsSetting.wire(context)), readMs = 1_500).use { socket ->
                val reply = socket.getInputStream().bufferedReader().readLine()
                Log.i(TAG, "call form: daemon says $reply")
                reply?.startsWith("FORM ") == true
            }
        }.getOrDefault(false)
    }

    /** Ask the daemon not to record the phone call starting now. Whether it
     *  understood: an older one hangs up, and the saver deletes it after. */
    suspend fun skipCall(context: Context, skip: Boolean): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            open(context, COMMAND_SKIP, byteArrayOf(if (skip) 1 else 0), readMs = 1_500).use { socket ->
                socket.getInputStream().bufferedReader().readLine()?.startsWith("SKIP ") == true
            }
        }.getOrDefault(false)
    }

    /**
     * Tell the daemon which messenger apps' calls to record. It arms its
     * audio policy with the first and disarms with the last; see Voip in the
     * daemon. Best-effort, like the mode: a daemon too old to know the command
     * hangs up, records no messenger calls, and is replaced at the next revive
     * because its build no longer matches this app's.
     */
    suspend fun setVoipApps(context: Context): Boolean = settingSends.withLock { sendVoipApps(context) }

    private suspend fun sendVoipApps(context: Context): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            open(context, COMMAND_SET_VOIP, nameFrame(VoipApps.wire(context)), readMs = 1_500).use { socket ->
                val reply = socket.getInputStream().bufferedReader().readLine()
                Log.i(TAG, "voip: daemon says $reply")
                reply?.startsWith("VOIP ") == true
            }
        }.getOrDefault(false)
    }

    /** The mode the daemon should be in right now, from the app's settings. */
    internal fun currentMode(context: Context): Int = when (CoverageHistory.current(context)) {
        CoverageHistory.State.OFF -> MODE_OFF
        // Never current: only noted (CoverageHistory.State.SETUP).
        CoverageHistory.State.SETUP -> MODE_OFF
        CoverageHistory.State.AUTOMATIC -> MODE_AUTOMATIC
        CoverageHistory.State.ASK_FIRST -> MODE_ON_DEMAND
        CoverageHistory.State.PHONE_CALLS_OFF ->
            if (RecordingMode.of(context) == RecordingMode.AUTOMATIC) MODE_AUTOMATIC_APPS else MODE_ON_DEMAND_APPS
    }

    /**
     * The secret shared with the daemon: it wakes the recording service with
     * it, and since protocol 2 every loopback command is proved with it.
     *
     * Generated once and kept in preferences. It has to survive across app
     * restarts because the daemon outlives them: a token minted on every launch
     * would be wrong the moment the app process was recreated while the daemon
     * was not, which is the normal case. It reaches the daemon only through
     * its environment at spawn (see ensureRunning) and never crosses a socket.
     * Made under a lock, as DeepLink's is: asked for by two at once before
     * there was one, each made its own, and a command proved with the one
     * not kept was refused (seen in the app's tests, 2026-11-08: the
     * answering machine screen's checks and its test call's watch, asking
     * at once against a fake recorder).
     */
    @Synchronized
    fun token(context: Context): String {
        val prefs = Prefs.of(context)
        prefs.getString(KEY_TOKEN, null)?.let { return it }
        val fresh = hex(ByteArray(24).also { random.nextBytes(it) })
        prefs.edit { putString(KEY_TOKEN, fresh) }
        return fresh
    }

    /**
     * Ask the daemon to exit, over loopback.
     *
     * DaemonLauncher.stop does this with `pkill` over ADB, and it is useless
     * exactly when it matters. Starting fresh closes the ADB session as
     * part of what it does, so by then there is no session left to send a kill
     * over, and the daemon survived every reset as an orphan holding port
     * 28472 until the phone was rebooted.
     *
     * Loopback has no such dependency, which is the whole reason this daemon
     * speaks over a socket in the first place. Only OUR daemon will take the
     * order: one from a previous install does not know this token and cannot
     * be told anything, so it is left to ensureRunning() to retire over ADB.
     */
    suspend fun quit(context: Context): Boolean =
        withContext(Dispatchers.IO) { quitReply(context) == QuitReply.BYE }

    /** What a daemon answers a quit with. BUSY means it is recording a call,
     *  fetching a file or settling a message handed over to it - or believes
     *  it is; see DaemonLauncher.retire. */
    internal enum class QuitReply { BYE, BUSY, NONE }

    /** "BYE" or "BUSY", as Commands.run() writes them; anything else, or
     *  nothing, is no answer. */
    internal fun parseQuitReply(line: String?): QuitReply = when {
        line == null -> QuitReply.NONE
        line.startsWith("BYE") -> QuitReply.BYE
        line.startsWith("BUSY") -> QuitReply.BUSY
        else -> QuitReply.NONE
    }

    /** One quit, and what came back. Blocking; callers are on the IO dispatcher. */
    internal fun quitReply(context: Context): QuitReply =
        try {
            open(context, COMMAND_QUIT, connectMs = 600, readMs = 1_500).use { socket ->
                parseQuitReply(socket.getInputStream().bufferedReader().readLine()).also { reply ->
                    Log.i(
                        TAG,
                        "daemon: quit " + when (reply) {
                            QuitReply.BYE -> "acknowledged"
                            QuitReply.BUSY -> "refused - it is busy with a call, a file or a message"
                            QuitReply.NONE -> "not acknowledged"
                        },
                    )
                }
            }
        } catch (t: Exception) {
            Log.w(TAG, "daemon: quit failed - ${t.message}")
            QuitReply.NONE
        }

    /**
     * Open a LIVE capture session. No longer used for calls - the daemon
     * records those to a file - but the self-test still records a short clip
     * this way to prove the HAL hands over voice-call audio.
     */
    suspend fun connect(context: Context, timeoutMs: Int = 3_000): Socket = handedOver {
        open(context, COMMAND_RECORD, connectMs = timeoutMs, readMs = LIVE_READ_MS)
    }

    /**
     * Fetch a finished recording the daemon wrote during a call.
     *
     * The daemon streams the whole file back over this socket - the same framed
     * Opus the app used to read live, but complete and at rest. Reading it is
     * offline: the OS can throttle this app to a crawl and the only cost is a
     * slower copy, never lost audio, because the audio is already on disk.
     */
    suspend fun fetch(context: Context, name: String, timeoutMs: Int = 3_000): AudioStream.Fetched {
        // Asked first, of the recorder answering now: one from before 1.2
        // sends no length, and an app speaks to it for days after an update.
        // The reply says which it is (AudioStream); the answer settles only
        // a reply with nothing in it - null, unanswered, reads it as cut off.
        val lengthFirst = withContext(Dispatchers.IO) { probe(context)?.fetchLength }
        val socket = handedOver {
            open(context, COMMAND_FETCH, nameFrame(name), connectMs = timeoutMs, readMs = FETCH_READ_MS)
        }
        return AudioStream.Fetched(socket, lengthFirst)
    }

    /**
     * The socket [opening] makes on the IO dispatcher, handed to the caller -
     * or closed, if the caller was cancelled meanwhile. withContext then
     * throws instead of returning, and the socket it had opened was dropped
     * unclosed: the self-test's time limit running out in its connect, or a
     * fetch whose service went (read from the code, 2026-11-14).
     */
    internal suspend fun handedOver(opening: () -> Socket): Socket {
        val opened = java.util.concurrent.atomic.AtomicReference<Socket?>()
        try {
            return withContext(Dispatchers.IO) { opening().also { opened.set(it) } }
        } catch (e: CancellationException) {
            opened.get()?.let { runCatching { it.close() } }
            throw e
        }
    }


    /** The recorder's files, and whether the list is known to be whole: one
     *  ending with its count, from a recorder that says it ends them
     *  (Wire.LIST_END). An older recorder's, read to its end as before, may
     *  be cut short unseen: a file missing from it is no proof the file is
     *  gone (the reconcile's stale pass). [names] are finished, to fetch;
     *  [open] the one being written now (since 1.16.1: an older recorder
     *  left it out, and its call read "Not recorded" until it closed), never
     *  fetched - finished, it is listed by name. */
    internal data class Listing(val names: List<String>, val whole: Boolean, val open: List<String> = emptyList()) {
        /** Every file it holds, finished or being written. */
        val held: List<String> get() = names + open
    }

    /** The recorder's last answer to a ping: what it does besides, without
     *  a ping of its own before every list. Its build changes in a process
     *  only by a revive, which pings it first. */
    @Volatile
    private var lastAnswer: Answer? = null

    /** [Listing], asked now: the calls recorded and not saved yet, as the
     *  Calls tab, the missed-call check and a save's lookup count them (its
     *  [Listing.held]), and what to fetch ([Listing.names]). Null when the
     *  recorder could not be asked, which the missed-call check must not
     *  mistake for nothing pending. */
    internal suspend fun listingOrNull(context: Context): Listing? = withContext(Dispatchers.IO) {
        runCatching {
            val ends = (lastAnswer ?: probe(context))?.listEnd == true
            open(context, COMMAND_LIST).use { socket ->
                listingFrom(socket.getInputStream().bufferedReader().readLines(), ends)
            }
        }.getOrNull()
    }

    /**
     * What a LIST reply holds: whole when it ends with how many it sent
     * (Checks.listEnd, "end N"). Read to its end before, a reply cut off -
     * the recorder ended mid-way, an unplug - or one with nothing it could
     * list was "these are all": the reconcile took a file missing from it as
     * gone, and the save it finished let the next collection delete the
     * recorder's only copy of a lost part (review round 10). From a recorder
     * that says it ends them ([ends]: list-end in its pong), a reply without
     * its end is none; from an older one, or one whose pong was not had - a
     * ping timed out as a recorder came up - it is read to its end as
     * before, not known whole, and only names in the recorder's form are
     * names: a 1.2 reply read so had "end 1" saved as a recording (review
     * rounds 12 and 13). A whole reply's "open <name>" is the file being
     * written ([Listing.open], 1.16.1); an older recorder sends none. Pure.
     */
    internal fun listingFrom(lines: List<String>, ends: Boolean = true): Listing? {
        val read = lines.map { it.trim() }.filter { it.isNotEmpty() }
        val end = read.lastOrNull()?.takeIf { it.startsWith(LIST_END) }
        if (end != null && end.removePrefix(LIST_END).toIntOrNull() == read.size - 1) {
            val (open, names) = read.dropLast(1).partition { it.startsWith(LIST_OPEN) }
            return Listing(names, whole = true, open = open.map { it.removePrefix(LIST_OPEN) })
        }
        if (ends) return null
        // Only names in the recorder's form, as every recorder's LIST has
        // sent: a reply cut inside its end ("en") was a name too (review
        // round 13).
        return Listing(read.filter { it.startsWith("jemrec_rec_") && it.endsWith(".dat") }, whole = false)
    }

    /** What the recorder's last line of a whole LIST reply starts with. */
    private const val LIST_END = "end "

    /** What a LIST line for the file being written starts with (1.16.1). */
    private const val LIST_OPEN = "open "

    /** Delete a recording from the daemon's scratch area once it is saved. */
    suspend fun deleteRecording(context: Context, name: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            open(context, COMMAND_DELETE, nameFrame(name), readMs = 1_500).use { socket ->
                val reply = ByteArray(3)
                val n = socket.getInputStream().read(reply)
                n >= 2 && reply[0] == 'O'.code.toByte()
            }
        }.getOrDefault(false)
    }

    /**
     * The mode as the settings say it now ([currentMode]), sent to the
     * recorder: what every send of the mode is - an Off's, a revive's, the
     * screen's check, the self-test's correction. One at a time, each read
     * as it is sent: two at once, a check's read before an Off was saved
     * could reach the recorder after the Off's own, and leave it recording
     * calls with JemRec off.
     */
    suspend fun sendMode(context: Context): Boolean = modeSends.withLock { setDaemonMode(context, currentMode(context)) }

    private val modeSends = Mutex()

    /**
     * Push the recording policy to the daemon: OFF (recorder switch off),
     * AUTOMATIC (record every call from off-hook), or ON_DEMAND (record nothing
     * until the user answers the start-of-call prompt with yes), or either of
     * those for messenger calls alone. The shell UID cannot read the app's
     * prefs, so the daemon has to be told. Best-effort; a daemon that has never
     * been told records nothing.
     *
     * True once it is in the [mode]: it answers with the one in force, and one
     * from before 1.24 keeps the mode it had when sent one it does not know.
     * With any answer taken for a yes, the self-test would say "corrected" of
     * a recorder still recording phone calls. That one is replaced at the next
     * start, its build being another.
     */
    private suspend fun setDaemonMode(context: Context, mode: Int): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            open(context, COMMAND_SET_ENABLED, byteArrayOf(mode.toByte()), readMs = 1_500).use { socket ->
                socket.getInputStream().bufferedReader().readLine()?.trim() == mode.toString()
            }
        }.getOrDefault(false)
    }

    /**
     * On-demand yes: tell the daemon to start recording the call in progress,
     * from now. Returns the recording's name, or null if it could not start
     * (usually the call ended first). The daemon captures the rest of the call
     * to a file, which the app collects at CALL_ENDED like any other.
     */
    suspend fun startOnDemand(context: Context): String? = withContext(Dispatchers.IO) {
        runCatching {
            open(context, COMMAND_START).use { socket ->
                socket.getInputStream().bufferedReader().readLine()?.trim()?.ifBlank { null }
            }
        }.getOrNull()
    }

    /**
     * What the daemon says its call watch has heard - see Wire.COMMAND_WATCH
     * for why the self-test needs it. Times are wall-clock millis on this
     * phone, 0 for never.
     */
    internal data class Watch(
        /** When the daemon started: calls before this are not its business. */
        val since: Long,
        val watching: Boolean,
        /** Whether the thread that delivers call events still runs. */
        val looperOk: Boolean,
        val mode: Int,
        /** Whether the daemon believes a call is up right now. */
        val inCall: Boolean,
        val events: Int,
        val lastEvent: Long,
        val offHooks: Int,
        val lastOffHook: Long,
        /** When the recording in progress started, or 0 if there is none. */
        val recordingSince: Long,
        /** How many messenger apps it was told to record, and whether its
         *  audio policy is registered; null from a daemon too old to say. */
        val voipApps: Int? = null,
        val voipArmed: Boolean = false,
        /** Whether it holds exact call tracking switched on - the setting it
         *  was sent (Tracking.trackingOn), which SettingsSync compares, not
         *  whether Android has the permission allowed now; null if it cannot
         *  say. */
        val tracking: Boolean? = null,
        /** Whether its answering machine is on and it holds a greeting; null
         *  from a recorder too old to say. */
        val answer: Boolean? = null,
        val greeting: Boolean? = null,
        /** The settings as the recorder holds them, each in the form this
         *  app sends it - the messenger apps' list, the bit rate, the call
         *  form, the answering machine's "on,seconds,route" - and which
         *  greeting it has; null from a recorder before 1.14, which does not
         *  say (SettingsSync). */
        val voipList: String? = null,
        val quality: String? = null,
        val form: String? = null,
        val answering: String? = null,
        val greetingId: Greeting.Id? = null,
    )

    /** "WATCH 1 since=... watching=1 looper=ok ..."; null for anything else,
     *  including a format this app does not know. */
    internal fun parseWatch(line: String?): Watch? {
        val parts = line?.trim()?.split(' ')?.filter { it.isNotEmpty() } ?: return null
        if (parts.size < 2 || parts[0] != "WATCH" || parts[1] != "1") return null
        val fields = parts.drop(2).associate { it.substringBefore('=') to it.substringAfter('=', "") }
        fun long(key: String) = fields[key]?.toLongOrNull()
        fun int(key: String) = fields[key]?.toIntOrNull()
        return Watch(
            since = long("since") ?: return null,
            watching = fields["watching"] == "1",
            looperOk = fields["looper"] == "ok",
            mode = int("mode") ?: return null,
            inCall = fields["call"] == "1",
            events = int("events") ?: return null,
            lastEvent = long("lastevent") ?: return null,
            offHooks = int("offhooks") ?: return null,
            lastOffHook = long("lastoffhook") ?: return null,
            recordingSince = long("recording") ?: return null,
            voipApps = int("voip"),
            voipArmed = fields["voiparmed"] == "1",
            tracking = fields["tracking"]?.let { it == "1" },
            answer = fields["answer"]?.let { it == "1" },
            greeting = fields["greeting"]?.let { it == "1" },
            voipList = fields["voipapps"],
            quality = fields["quality"],
            form = fields["form"],
            answering = fields["answering"],
            greetingId = long("greetingbytes")?.let { Greeting.Id(it, fields["greetingsum"]?.ifEmpty { null }) },
        )
    }

    /** The daemon's report on its call watch; null if there is none to be
     *  had, most often from a daemon too old to give one - it hangs up on the
     *  command. */
    internal suspend fun watch(context: Context): Watch? = withContext(Dispatchers.IO) {
        runCatching {
            open(context, COMMAND_WATCH).use { socket ->
                parseWatch(socket.getInputStream().bufferedReader().readLine())
            }
        }.getOrNull()
    }

    /** The recorder's account of the last call it recorded, for Copy a
     *  report (LastCallReport); null if there is none to be had - no
     *  recorder, or one too old to know the command. */
    internal suspend fun callReport(context: Context): String? = withContext(Dispatchers.IO) {
        runCatching {
            open(context, COMMAND_REPORT).use { socket ->
                socket.getInputStream().bufferedReader().readText().trim().ifBlank { null }
            }
        }.getOrNull()
    }

    /** Two big-endian length bytes then the UTF-8 name, as the daemon reads it. */
    private fun nameFrame(name: String): ByteArray {
        val bytes = name.toByteArray(Charsets.UTF_8)
        require(bytes.size <= 512) { "recording name too long" }
        return byteArrayOf((bytes.size ushr 8).toByte(), bytes.size.toByte()) + bytes
    }
}
