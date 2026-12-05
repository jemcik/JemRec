package com.jemcik.jemrec.adb

import com.jemcik.jemrec.adb.AdbTransport.ConnectOutcome

/**
 * Wireless debugging's port connected to: the port the finder gives
 * (AdbdFinder), and one whose session does not show itself as the phone's
 * shell (AdbTransport.prove) passed over for the next port that answers as
 * adbd - up to [MAX_PORTS] in all.
 *
 * Until 1.14 the first port that answered was the only one tried. The probe
 * stops at the first port that answers as adbd (LoopbackProbe), so with
 * mDNS silent - often on the Android 12 and 13 AVDs - another app's listener
 * below adbd's port would fail every start while it was there (1.11's
 * review round 2, #2; read from the code, not seen on a phone). Other tools
 * that start over adbd take the first answer too (Shizuku's AdbMdns, LADB's
 * DnsDiscover, AppManager's AdbUtils); Stellar's starter and CallVault's
 * loopback move on to the next candidate when one fails (clones read
 * 2026-12-03). None of them proves the session is the shell.
 *
 * And the outcome read NOT_FOUND, which the header took for a Wi-Fi Android
 * had not allowed with the switch on and adbd running (1.11's round 4, #2):
 * a session that was taken but not shown to be the shell is UNPROVED now -
 * something answered, so nothing says adbd was not found, and switching
 * Wireless debugging off and on (Revive's cycle after NOT_FOUND) is not for
 * it.
 *
 * The decisions only, in plain Kotlin; [World] is AdbTransport's (libadb and
 * the finder), a fake in WirelessConnectTest.
 */
internal class WirelessConnect(private val world: World) {

    interface World {
        /** A look for adbd, [passOver] not taken (AdbdFinder.find). */
        suspend fun find(lookMs: Long, passOver: Set<Int>): AdbdFinder.Found

        /** A connect on [port], and its session's proof. */
        suspend fun tryPort(port: Int): PortTry
        fun now(): Long
    }

    /** One port's connect and proof. */
    data class PortTry(
        val accepted: Boolean,
        /** Connects made: more than one where a quick failure was tried again. */
        val tries: Int,
        /** Why the connect failed, if it did - also of one that took a retry. */
        val failure: String?,
        /** Null when the session showed itself as the shell, or none was
         *  taken; else why not (AdbTransport.NOT_SHELL, GONE). */
        val unproved: String?,
    )

    data class Result(
        val outcome: ConnectOutcome,
        /** The port connected on, or the last one tried that failed
         *  otherwise than by its proof; 0 for none. */
        val port: Int,
        /** Why [port] did not take the connect, or its session's proof. */
        val failure: String?,
        /** The ports whose session did not show itself as the shell, in turn. */
        val passedOver: List<Int>,
        /** The last look. */
        val found: AdbdFinder.Found,
        val tries: Int,
    ) {
        /** What Wireless debugging's side did, for the connect's failure:
         *  each port passed over, then how the last try ended. */
        fun words(): String = buildList {
            passedOver.forEach { add("the session on $it ${AdbTransport.NOT_SHELL}") }
            when {
                port > 0 && failure == AdbTransport.GONE -> add("the session on $port $failure")
                port > 0 -> add("adbd on $port did not take the connect ($failure)")
                // The last look found nothing; else the last port is in the list.
                found.port == null -> add(if (passedOver.isEmpty()) "no adbd found" else "no other adbd found")
            }
        }.joinToString("; ")
    }

    /**
     * Looks and connects until a session shows itself as the shell, or a
     * look finds nothing more. The first look has [timeoutMs], the caller's
     * time; one after a port passed over has what is left of it, and at
     * least [FURTHER_LOOK_MS] - a look whose probe sweeps once or twice (the
     * Honor's 1.2 s, the AVDs' up to 3.5 s; LoopbackProbe), so a port passed
     * over late in the caller's time still gets a look of its own.
     */
    suspend fun attempt(timeoutMs: Long): Result {
        val passedOver = mutableListOf<Int>()
        val end = world.now() + timeoutMs
        while (true) {
            val lookMs = if (passedOver.isEmpty()) timeoutMs else maxOf(end - world.now(), FURTHER_LOOK_MS)
            val found = world.find(lookMs, passedOver.toSet())
            val port = found.port
                ?: return Result(
                    if (passedOver.isEmpty()) ConnectOutcome.NOT_FOUND else ConnectOutcome.UNPROVED,
                    0, null, passedOver.toList(), found, 0,
                )
            val tried = world.tryPort(port)
            fun end(outcome: ConnectOutcome, at: Int, why: String?) =
                Result(outcome, at, why, passedOver.toList(), found, tried.tries)
            when {
                !tried.accepted -> return end(ConnectOutcome.REFUSED, port, tried.failure)
                tried.unproved == null -> return end(ConnectOutcome.CONNECTED, port, tried.failure)
                // Gone before its proof - adbd restarted, a cable taken: whose
                // it was is not known, so it is not passed over; but taken it
                // was, and the same holds as for one not shown.
                tried.unproved != AdbTransport.NOT_SHELL -> return end(ConnectOutcome.UNPROVED, port, tried.unproved)
                else -> {
                    passedOver += port
                    // No port taken: the last one's tries are not this end's
                    // to name (1.14's review round 1, A n2).
                    if (passedOver.size >= MAX_PORTS) {
                        return Result(ConnectOutcome.UNPROVED, 0, null, passedOver.toList(), found, 0)
                    }
                }
            }
        }
    }

    companion object {
        /** Ports tried in one connect: adbd's and two others'. */
        const val MAX_PORTS = 3

        const val FURTHER_LOOK_MS = 5_000L
    }
}
