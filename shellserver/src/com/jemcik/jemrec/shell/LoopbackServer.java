package com.jemcik.jemrec.shell;

import com.genymobile.scrcpy.FakeContext;
import com.genymobile.scrcpy.audio.AudioCaptureException;
import com.genymobile.scrcpy.util.Ln;

import android.os.Looper;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.BindException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The recorder's port on loopback: bound, each connection on a thread of its
 * own, who connects checked, and the handshake every command is proved with.
 * What each command does is Commands'.
 */
final class LoopbackServer {

    private LoopbackServer() {
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    /** Sessions run concurrently, one thread each. Eight is more than the app
     *  has callers; past it a connection is dropped rather than queued. */
    private static final int MAX_SESSIONS = 8;
    static final AtomicInteger sessions = new AtomicInteger();
    /** Pings since the last heartbeat line. Counted there rather than logged
     *  one by one: the keep-alive pings several times a visit, all day. */
    static final AtomicInteger pings = new AtomicInteger();
    static volatile int listenPort = Main.DEFAULT_PORT;

    /** A refusal is logged at most this often, with a running count, so a
     *  process hammering the port cannot fill the log with itself; so are a
     *  connection dropped past MAX_SESSIONS and a bare ping gone before its
     *  answer, each kind on its own (LogLimit). */
    private static final long LOG_GAP_MS = 10 * 1000L;
    /** With its own lock, LogLimit's. It was the call lock, held across the
     *  read of /proc/net/tcp that names the caller: a refused connection
     *  kept a call's start or end waiting on it, and the other way round,
     *  for nothing the two share. */
    private static final LogLimit REFUSALS = new LogLimit(LOG_GAP_MS);
    private static final LogLimit DROPS = new LogLimit(LOG_GAP_MS);
    private static final LogLimit PONGS_LOST = new LogLimit(LOG_GAP_MS);

    /** Six seconds of patience for a predecessor to let go of the port. */
    private static final int BIND_ATTEMPTS = 15;
    private static final long BIND_RETRY_MS = 400L;

    /** Reading the command must not be able to hang the accept loop forever. */
    private static final int COMMAND_TIMEOUT_MS = 5000;

    /**
     * Take the port, allowing for a predecessor that has not finished dying.
     *
     * One attempt was enough to lose the recorder outright. The app pkills the
     * old daemon and starts this one; if the kernel has not reaped the old
     * process yet the bind fails with EADDRINUSE, the accept loop stops and
     * this process exits - so the kill worked and the replacement never
     * arrived, leaving a phone that silently records nothing. Retrying costs a
     * few seconds in the one case that used to be fatal.
     */
    private static ServerSocket bind(int port) throws Exception {
        BindException last = null;
        for (int attempt = 0; attempt < BIND_ATTEMPTS; attempt++) {
            try {
                // Backlog 8, not 1. The accept loop is single-threaded, so while
                // one session runs every other connect waits in this queue - and
                // with a backlog of one, a second caller (the keep-alive and a
                // resume arriving together) was REFUSED, which the app read as
                // "dead" and "port free" and answered by spawning a duplicate
                // that then died on EADDRINUSE. Eight covers every caller the
                // app has, several times over, and costs nothing.
                return new ServerSocket(port, 8, InetAddress.getByAddress(new byte[] {127, 0, 0, 1}));
            } catch (BindException e) {
                last = e;
                Ln.w("port " + port + " still held, retrying");
                Shell.sleep(BIND_RETRY_MS);
            }
        }
        throw last;
    }

    static void acceptLoop(int port) {
        try {
            // Bound explicitly to loopback, so this is never exposed to a
            // network even momentarily, on any interface, in any Wi-Fi state.
            ServerSocket server = bind(port);
            Ln.i("jemrec-capture build " + Main.BUILD + " listening on 127.0.0.1:" + port
                    + " (uid " + android.os.Process.myUid() + ")");

            while (true) {
                Socket client = server.accept();
                // EACH CONNECTION ON ITS OWN THREAD. Sessions used to run here
                // one after another, so a slow client held every other one in
                // the backlog: a FETCH to an app the OS had frozen mid-copy
                // blocked the pings queued behind it, and unanswered pings are
                // what the app reads as a dead recorder. Bounded, so a process
                // opening connections and going quiet ties up a handful of
                // threads for a few seconds each, not the daemon.
                if (sessions.get() >= MAX_SESSIONS) {
                    // At most once in LOG_GAP_MS, with its count: a process
                    // opening connections in a loop said a line for each.
                    long dropped = DROPS.count(SystemClock.elapsedRealtime());
                    if (dropped > 0) {
                        Ln.w("session: " + MAX_SESSIONS + " already open, dropped a connection (" + dropped
                                + " so far) from " + peer(client));
                    }
                    Shell.closeQuietly(client);
                    continue;
                }
                sessions.incrementAndGet();
                Thread worker = new Thread(() -> serve(client), "jemrec-session");
                worker.setDaemon(true);
                worker.start();
            }
        } catch (Throwable t) {
            Ln.e("acceptor stopped", t);
            Looper.getMainLooper().quitSafely();
        }
    }

    private static void serve(Socket client) {
        try {
            if (!fromJemRec(client)) {
                refuse(client, "not JemRec");
                return;
            }
            session(client);
        } catch (AudioCaptureException e) {
            // Already logged by the capture layer with a specific reason. One
            // failed session must not kill the daemon: there is no ADB around
            // to restart it.
            Ln.e("session failed to start capture");
        } catch (Exception e) {
            if (Checks.clientGone(e)) {
                // At info, as nginx and OpenSSH log a client's end
                // (ngx_connection_error; packet.c, sshpkt_fatal).
                Ln.i("session: the client went away: " + e);
            } else {
                Ln.e("session ended with an error", e);
            }
        } finally {
            Shell.closeQuietly(client);
            sessions.decrementAndGet();
        }
    }

    private static void session(Socket client) throws Exception {
        // The timeout stays on for the whole session. Every read here is a
        // header - a command, a proof, a name - and the one long transfer,
        // FETCH, is a write. It used to be lifted after the first byte, which
        // let a client send 'F' and nothing more to park the acceptor for good.
        client.setSoTimeout(COMMAND_TIMEOUT_MS);
        int first;
        String end = "";
        try {
            first = client.getInputStream().read();
        } catch (IOException e) {
            // A reset or a silence where the first byte belongs: a client
            // gone, as an end of stream (-1) says, and refused as one below -
            // not the recorder's error (Handshake.prove), named as it came.
            first = -1;
            end = ", " + e;
        }

        if (first == Wire.COMMAND_PING) {
            try {
                Commands.pong(client);
            } catch (IOException e) {
                // Gone before its answer - a reset at once, as a close alone
                // lets the write through. Only JemRec, the shell, root or a
                // caller the table could not name get here, or any caller
                // while JemRec's own uid cannot be read (fromJemRec); none
                // has proved itself: at most once in LOG_GAP_MS, with its
                // count. Not a refusal - a bare ping needs no proof - but a
                // client's end: at info, as after the proof.
                long lost = PONGS_LOST.count(SystemClock.elapsedRealtime());
                if (lost > 0) {
                    Ln.i("session: a ping hung up before its answer (" + lost + " so far): " + e);
                }
            }
            return;
        }
        if (first != Wire.COMMAND_HELLO) {
            refuse(client, "no handshake (first byte " + first + end + ")");
            return;
        }
        if (!authenticate(client)) {
            return;
        }

        Commands.run(client);
    }

    /**
     * The handshake (see Handshake), from the daemon's side. True once the
     * client has proved it knows the token; false - already logged, nothing
     * sent that helps anyone - otherwise.
     */
    private static boolean authenticate(Socket client) throws IOException {
        String refused = Handshake.prove(client.getInputStream(), client.getOutputStream(), Main.appToken, RANDOM);
        if (refused != null) {
            refuse(client, refused);
            return false;
        }
        return true;
    }

    /** Log a refused connection - throttled, counted, and with the uid that
     *  made it, which is the one fact worth having about a refusal. */
    static void refuse(Socket client, String why) {
        // Monotonic: a wall clock set back would mute the log for as long.
        long refused = REFUSALS.count(SystemClock.elapsedRealtime());
        if (refused > 0) {
            Ln.w("session: refused (" + refused + " so far) from " + peer(client) + " - " + why);
        }
    }

    /**
     * Who is on the other end of a loopback connection: the uid owning the
     * client's socket, from /proc/net/tcp, which shell may read and which lists
     * every socket on the phone with its owner. Diagnostic only - the refusal
     * is decided by then - but "which app" is the whole question a refusal
     * raises. -1 if the table cannot be read or the socket is not in it.
     */
    private static int peerUid(Socket client) {
        String[] row = clientRow(client);
        return row == null ? -1 : uidOf(row);
    }

    /** The refusal's peer, said: peerUid, and whether its socket is closed
     *  already (Checks.peerOf). */
    private static String peer(Socket client) {
        String[] row = clientRow(client);
        return row == null ? Checks.peerOf(null, -1) : Checks.peerOf(row[3], uidOf(row));
    }

    /** The client's row of /proc/net/tcp or tcp6, in its columns; null if
     *  the tables cannot be read or the socket is not in them. */
    private static @Nullable String[] clientRow(Socket client) {
        int clientPort = client.getPort();
        for (String table : new String[]{"/proc/net/tcp", "/proc/net/tcp6"}) {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(new FileInputStream(table), StandardCharsets.UTF_8))) {
                String line = reader.readLine(); // the header
                while ((line = reader.readLine()) != null) {
                    String[] f = line.trim().split("\\s+");
                    if (f.length < 8) {
                        continue;
                    }
                    // The CLIENT's row: its local port is what we see as the
                    // remote one, and its remote port is ours.
                    if (portOf(f[1]) == clientPort && portOf(f[2]) == listenPort) {
                        return f;
                    }
                }
            } catch (Throwable ignored) {
                // Not readable, or not in the shape expected: unknown it is.
            }
        }
        return null;
    }

    private static int uidOf(String[] row) {
        try {
            return Integer.parseInt(row[7]);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * JemRec itself, or the shell (adb, and the tools run over it): the only
     * callers this daemon has. Anything else is turned away before a byte is
     * read. Unknown - the table could not be read, or the app's uid not found
     * - is let through to the handshake.
     */
    private static boolean fromJemRec(Socket client) {
        int uid = peerUid(client);
        if (Checks.callerAllowed(uid, appUid(false))) {
            return true;
        }
        // Reinstalled since this daemon started, perhaps: a new uid. Asked
        // again once before turning the caller away.
        return Checks.callerAllowed(uid, appUid(true));
    }

    private static volatile int appUid = -1;

    private static int appUid(boolean fresh) {
        if (fresh || appUid < 0) {
            try {
                appUid = FakeContext.get().getPackageManager().getPackageUid(Main.APP_PACKAGE, 0);
            } catch (Throwable t) {
                appUid = -1;
            }
        }
        return appUid;
    }

    /** The port half of a /proc/net/tcp address, "0100007F:6F38" -> 28472. */
    private static int portOf(String address) {
        return Integer.parseInt(address.substring(address.lastIndexOf(':') + 1), 16);
    }
}
