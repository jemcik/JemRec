package com.jemcik.jemrec.shell;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * The loopback protocol as the recorder speaks it: the command bytes, every
 * line it answers with, and the name frames it reads. Plain Java, so
 * daemon-tests holds each line to shellserver/tests/fixtures/protocol.txt -
 * the replies the app's own tests read with the app's parsers. The two sides
 * are written apart, and an app talks to whatever recorder is running, an
 * older one for days off Wi-Fi too: a line changes only on both at once.
 * What each command does is Commands'; the connection and the handshake,
 * LoopbackServer's and Handshake's.
 */
final class Wire {

    private Wire() {
    }

    /** A command's value byte for off or on: 0 or 1. A byte that never came
     *  - the app stopped mid-send - reads as -1, and is neither. */
    static boolean isOffOrOn(int value) {
        return value == 0 || value == 1;
    }

    /** The byte after a go-ahead and a test's arming: whether the greeting
     *  ends in the beep. Only a 0 says no: a byte that never came reads as
     *  -1, and a caller told when to speak is the safer of the two. */
    static boolean isBeepWanted(int value) {
        return value != 0;
    }

    /** The protocol's version, answered with every ping: see Handshake for
     *  what version 2 brought. */
    static final int PROTOCOL_VERSION = 2;
    /** The first byte of a connection that proves itself (Handshake). */
    static final int COMMAND_HELLO = 'A';

    static final int COMMAND_PING = 'P';
    static final int COMMAND_RECORD = 'R';

    /**
     * THE DAEMON RECORDS TO A FILE; THE APP COLLECTS IT AFTERWARDS.
     *
     * The app used to read the live audio over this socket and mux it as the
     * call ran. That put a backgrounded, throttleable app process on the
     * real-time path: on this phone Honor's iAware freezes JemRec while another
     * app (the dialer) is in front, its socket reader stalls, and the tail of
     * the call is lost when the socket closes. Measured - a 57s call arrived as
     * 35s, ~620 packets discarded.
     *
     * So the daemon - shell uid, outside app management, never frozen - now
     * writes the whole call to /data/local/tmp itself, driven by its own call
     * watch, with no app in the loop. Afterwards the app FETCHes the finished
     * file over this socket at whatever pace the OS allows: a freeze there only
     * delays the copy, it cannot lose audio, because the audio is already on
     * disk complete.
     */
    static final int COMMAND_FETCH = 'F';
    static final int COMMAND_DELETE = 'D';
    static final int COMMAND_SET_ENABLED = 'E';
    static final int COMMAND_LIST = 'L';
    /** On-demand: the app tells the daemon to start recording the call in
     *  progress, once the user has said yes to the start-of-call prompt. */
    static final int COMMAND_START = 'S';

    /**
     * Report on the call watch, for the app's self-test.
     *
     * The self-test proved that this daemon answers and that the HAL hands over
     * voice-call audio, and on that alone it said "a call would be recorded" -
     * while the daemon was deaf to every call, its watch garbage-collected (see
     * CallWatch.callWatch). Measured: PASS straight after a call it had missed. Neither
     * check touches the watch, so the app now asks after it directly: when this
     * process started, whether the watch registered, whether the main looper
     * that delivers its events still runs, the mode, whether a call is up, how
     * many events and off-hooks there have been and when the last of each came,
     * and since when the current recording has run. The app holds that against
     * the phone's call log. One line, "WATCH 1 key=value ..."; a daemon older
     * than this hangs up on the command, which the app reads as too old to say.
     */
    static final int COMMAND_WATCH = 'W';
    static final int WATCH_FORMAT = 1;

    /** Four bytes where the codec id goes: the file the app asked for is not here. */
    static final String GONE = "gone";

    /**
     * Exit.
     *
     * The app used to stop this process with `pkill` over ADB, which works
     * right up until the moment it is most needed. Starting fresh closes the
     * ADB session as part of what it does, so by the time it wanted the daemon
     * gone it had already thrown away the only way it had of asking - and the
     * daemon carried on running as an orphan until the phone was rebooted.
     *
     * Over loopback there is no such dependency. The socket is the one channel
     * that is always there, which is the entire premise of this daemon.
     */
    static final int COMMAND_QUIT = 'Q';

    /**
     * Switch Wireless and USB debugging off, and go: "Turn all debugging off"
     * in the app's When JemRec is off, for apps that will not open while
     * debugging is on (issue #37). One byte follows: 1 to go, 0 to call off a
     * go still waiting. It waits, as QUIT does, while a call or a fetch is in
     * progress - so this process, never frozen, is the one that waits, rather
     * than an app that may be. USB debugging going off stops adbd, and adbd
     * takes this process with it (see Shield.keepShieldUp): starting it again is the
     * app's, on its On, over Wi-Fi. Replies OFF NOW, OFF AFTER CALL, OFF
     * CANCELLED, or OFF TOO LATE for a 0 that came once the switches were
     * being written: the app's On then waits for this process to be gone
     * before it puts them back, or these writes would land on its.
     */
    static final int COMMAND_DEBUGGING_OFF = 'O';

    /**
     * The messenger apps whose calls to record - see Voip. In the environment
     * at spawn (Launch.VOIP_ENV) and sent again whenever the user changes them, the
     * same way the recording mode is. Empty, the default, records none and
     * watches nothing.
     */
    static final int COMMAND_SET_VOIP = 'V';

    /**
     * EXACT CALL TRACKING. Telecom binds the app's in-call service
     * (CallTracker) for every phone call once MANAGE_ONGOING_CALLS is allowed
     * for the app's UID - allowing it for the package alone was not enough on
     * an Honor (measured: Telecom checked the op and bound nothing). Only
     * shell can allow it, so this process does: at start, when the app says
     * (COMMAND_SET_TRACKING), and again at each heartbeat in case the system
     * took it back - some ROMs revert it. Off withdraws it, and nothing is
     * bound.
     */
    static final int COMMAND_SET_TRACKING = 'T';

    /** Apps' own calls as the app's call tracker sees them (AppCallPicture,
     *  1.13.5): three bytes, how many are in front, how many ringing and how
     *  many in all, then eight, big-endian, when the app made them (its
     *  SystemClock.elapsedRealtime). Sent only to a recorder whose pong says
     *  APP_CALLS. Lower
     *  case: every capital letter is taken. */
    static final int COMMAND_APP_CALLS = 'a';

    /**
     * The rules on whose calls to record said no to a phone call while it was
     * still ringing or being dialled (the app's CallTracker knows the number
     * by then): do not record it. A recording that started a moment ago for
     * it - dialling takes the phone off-hook at once - is stopped and deleted.
     */
    static final int COMMAND_SKIP = 'K';

    /**
     * THE ANSWERING MACHINE - see AnswerMachine. Its settings ("on,seconds,
     * route") arrive in the environment at spawn and over 'N' when the user
     * changes them, the way the mode does, and default to off. The app's
     * go-ahead for a ringing call is 'Y' (four bytes, the delay in ms, or -1
     * to take it back; eight, when the app saw the ring; one, 0 for no beep
     * after the greeting); 'H' is Talk to them ('T') or Hang up ('H') during a
     * message; 'G' handles the greeting and 'X' the diagnostics.
     */
    static final int COMMAND_ANSWER_SETTINGS = 'N';
    static final int COMMAND_GO_AHEAD = 'Y';
    static final int COMMAND_HANDOVER = 'H';
    static final int COMMAND_GREETING = 'G';
    static final int COMMAND_DIAGNOSE = 'X';

    /**
     * The last call's report, for Copy a report in the app's Diagnostics: see
     * CallReport. Kept in a file as well, from the moment its recording
     * stops, so a recorder started again since - an update, a revive -
     * still has it.
     */
    static final int COMMAND_REPORT = 'C';

    /**
     * Notification access for the app's own listener (Listener): the app's
     * Show who called and Hide the debugging notification need it, and only
     * the shell can grant it. The app used to open an ADB session for it,
     * which needs Wireless debugging on - and LineageOS switches that off by
     * itself a second after a revive's session has started this process
     * (the OnePlus, 2026-11-12), so on that phone the switches could not be
     * turned on (Show who called, measured; Hide the debugging notification
     * goes the same way, read from the code). This process is the shell, up
     * whenever recording works: it grants the one component it names,
     * nothing the app could choose, and reads Android's list back for up to
     * two seconds (Listener). Replies LISTENER ok, or LISTENER failed; an
     * older recorder hangs up on it, and the app starts this one in its
     * place and asks again (Setup.grantNotificationAccess, since 1.5).
     */
    static final int COMMAND_ALLOW_LISTENER = 'B';

    /**
     * Keep JemRec paired - setup's question and setup's end, the switch in
     * Settings, and Start fresh's put back: one byte, 1 to turn Android's
     * pairing timeout off, 0 to put back what it was before (PairingTimeout). The app cannot keep what it was where the Custodian
     * can read it after an uninstall, and only something with shell rights
     * is sure to be allowed the write. Replies PAIRING ok, or PAIRING failed;
     * an older recorder hangs up on it, and the app asks again once a newer
     * one is up.
     */
    static final int COMMAND_KEEP_PAIRED = 'J';

    /**
     * Wireless debugging off, after a start (WirelessOff): the app asks once
     * its ADB session is closed and this process is up, and only for a
     * Wireless debugging JemRec switched on. Written off only while USB
     * debugging reads on, as this process reads both. Replies WIRELESS off,
     * WIRELESS already-off, WIRELESS usb-off (nothing written) or WIRELESS
     * refused (written, and it did not read back off); a recorder before 1.5
     * hangs up on it, and the app leaves the switch as it is until a newer
     * one is up.
     */
    static final int COMMAND_WIRELESS_OFF = 'I';

    /**
     * Developer options' own switch, as this process reads it: the shell,
     * told the truth where Android 17 may show apps 0 for on. The app asks
     * at an Off that is to hide them, to note for On only what was on
     * (DebugSwitchesOff): until 1.29.4 a 0 it could not trust was noted as
     * on, and On switched on Developer options the user had left off
     * (discussion #74). Only read. Replies DEVOPTIONS on, off or unread; a
     * recorder before 1.29.4 hangs up on it.
     */
    static final int COMMAND_DEVELOPER_OPTIONS = 'd';

    /**
     * THE QUALITY - Settings' choice of how many bits a second a recording is
     * given (Quality): a name frame holding the rate in bits a second, "32000".
     * It arrives in the environment at spawn too, and an unusable one keeps
     * the rate there was. Replies QUALITY and the rate the next recording
     * starts with; a recording under way keeps its own. An older recorder
     * hangs up on it, records at 128 kbps, and is replaced at the next revive.
     */
    static final int COMMAND_SET_QUALITY = 'Z';

    /**
     * Developer options' Default USB configuration (UsbDefault): one byte, 0
     * to read it, 1 to set it to none - No data transfer - which a data mode
     * there, with a secure lock, has Android stop adbd, and this process, at
     * every lock and unlock (#131). Replies USB default and the functions as
     * UsbManager's bits ("USB default 4" is File transfer, 0 none; set to
     * none already, nothing is written), USB setting (none is written after
     * this answer, which the write may outlast), USB busy (a call up or
     * ringing, or a fetch under way: nothing written) or USB unreadable (the
     * USB service could
     * not be asked). An older recorder hangs up on it, and the app asks again
     * once a newer one is up.
     */
    static final int COMMAND_USB_DEFAULT = 'U';

    /**
     * "Display over other apps" for the app's Record button over calls
     * (Overlay): one byte, 1 to allow it, 0 to take it back. Replies OVERLAY
     * ok once it reads as asked, or OVERLAY failed. An older recorder hangs up
     * on it, and the app opens Android's own page.
     */
    static final int COMMAND_SET_OVERLAY = 'M';

    /**
     * THE CALL'S FORM - Settings' Phone calls in mono (CallForm): a name
     * frame holding "stereo" or "mono". It arrives in the environment at
     * spawn too, and one that names no form keeps the form there was.
     * Replies FORM and the form the next phone call starts with; a call
     * under way keeps its own. Lower case: every capital letter is taken.
     * An older recorder hangs up on it, records in stereo, and is replaced
     * at the next revive.
     */
    static final int COMMAND_SET_CALL_FORM = 'f';

    /**
     * What this recorder does that an older one does not, said after its
     * build in the answer to a ping - words an older app skips. Two so far:
     * a LIST ends with how many it sent (LIST_END, Checks.listEnd); and
     * a fetch's reply starts with the file's length (COMMAND_FETCH), so a
     * transfer cut short - the recorder ended in the middle of it, as an
     * Honor's unplug or Android's memory reaper does - is told from a
     * finished one. Without it the app took the bytes it got for the whole
     * recording, saved that, and at the next collection dropped the
     * recorder's whole copy as one saved already. The protocol's version
     * stays 2: an app speaks to an older recorder for days after an update,
     * off Wi-Fi, and reads its fetches as before.
     */
    static final String FETCH_LENGTH = "fetch-length";

    /**
     * A fetch's length, the one FETCH_LENGTH announces: eight bytes,
     * big-endian, before the file - so the first four are 0 for any file
     * under 4 GiB, which is how the app tells a length from an older reply
     * (AudioStream). Bytes the session writes itself, with no stream around
     * the socket's: one there could not be closed - closing it closes the
     * socket's - and CodeQL counted it a leak (alert 132, 2026-11-19).
     */
    static byte[] fetchLength(long length) {
        return java.nio.ByteBuffer.allocate(Long.BYTES).putLong(length).array();
    }

    /**
     * The greeting's take sent whole ('G' then 'T'): its length first, in
     * four bytes, big-endian, 0 for none - as the app reads it
     * (DaemonClient.fetchTake, DataInputStream.readInt). Written as
     * fetchLength is, with no stream around the socket's (CodeQL alert 106,
     * the same as 132).
     */
    static byte[] takeLength(int length) {
        return java.nio.ByteBuffer.allocate(Integer.BYTES).putInt(length).array();
    }

    /** Its LIST ends with how many it sent (Checks.listEnd): said, as
     *  FETCH_LENGTH is, so an app reads a reply without it from an older
     *  recorder as before - one it speaks to for days after an update, off
     *  Wi-Fi - and takes one cut short from this one for no answer (review
     *  round 11: an older recorder's every list was no answer). */
    static final String LIST_END = "list-end";

    /** And it takes the app call tracker's pictures (COMMAND_APP_CALLS,
     *  1.13.5): an app sends none to an older recorder, which would close
     *  each with a warning, once a second of every call (review round 1). */
    static final String APP_CALLS = "app-calls";

    /** The answer to a ping, bare or proved: the protocol, this jar's
     *  build, and what it does besides (FETCH_LENGTH, LIST_END, APP_CALLS). */
    static String pong(String build) {
        return "PONG " + PROTOCOL_VERSION + " " + build + " " + FETCH_LENGTH + " " + LIST_END + " " + APP_CALLS;
    }

    /** QUIT: going, or not while a call or a fetch is in progress. */
    static final String BYE = "BYE";
    static final String BUSY = "BUSY";

    /** DEBUGGING_OFF's answers. */
    static final String OFF_NOW = "OFF NOW";
    static final String OFF_AFTER_CALL = "OFF AFTER CALL";
    static final String OFF_CANCELLED = "OFF CANCELLED";
    static final String OFF_TOO_LATE = "OFF TOO LATE";

    /** SET_ENABLED: the mode in force after it. */
    static String mode(int mode) {
        return String.valueOf(mode);
    }

    /** APP_CALLS: the picture taken. */
    static String appCalls(int inFront, int ringing, int total) {
        return "APPCALLS " + inFront + " " + ringing + " " + total;
    }

    static String track(boolean on) {
        return "TRACK " + (on ? "on" : "off");
    }

    /** COMMAND_ALLOW_LISTENER's answer: whether Android lists the app's
     *  listener as allowed, read back after the grant. */
    static String listener(boolean allowed) {
        return "LISTENER " + (allowed ? "ok" : "failed");
    }

    /** COMMAND_KEEP_PAIRED's answer: whether the timeout reads as asked. */
    static String pairing(boolean ok) {
        return "PAIRING " + (ok ? "ok" : "failed");
    }

    /** COMMAND_WIRELESS_OFF's answers (WirelessOff.off). */
    static final String WIRELESS_SWITCHED_OFF = "WIRELESS off";
    static final String WIRELESS_ALREADY_OFF = "WIRELESS already-off";
    static final String WIRELESS_USB_OFF = "WIRELESS usb-off";
    static final String WIRELESS_REFUSED = "WIRELESS refused";
    /** Written, and its read-back could not be read (Reads): whether it went
     *  off is not known. Since 1.16.1; an older app reads it as no answer. */
    static final String WIRELESS_UNREAD = "WIRELESS unread";

    /** COMMAND_DEVELOPER_OPTIONS' answer, from what `settings get` said
     *  ([read], Globals.read): off for 0 and for never set ("null"), on for
     *  any other value, as AOSP's Settings has it, and unread where it could
     *  not be read. */
    static String developerOptions(@Nullable String read) {
        return "DEVOPTIONS " + (read == null ? "unread" : "0".equals(read) || "null".equals(read) ? "off" : "on");
    }

    /** COMMAND_USB_DEFAULT's answers (UsbDefault.decide). */
    static String usbDefault(long functions) {
        return "USB default " + functions;
    }

    static final String USB_SETTING = "USB setting";
    static final String USB_BUSY = "USB busy";
    static final String USB_UNREADABLE = "USB unreadable";

    /** COMMAND_SET_OVERLAY's answer: whether the op reads as asked. */
    static String overlay(boolean ok) {
        return "OVERLAY " + (ok ? "ok" : "failed");
    }

    /** COMMAND_SET_QUALITY's answer: the rate the next recording starts with. */
    static String quality(int bps) {
        return "QUALITY " + bps;
    }

    /** COMMAND_SET_CALL_FORM's answer: the form the next phone call starts with. */
    static String callForm(CallForm form) {
        return "FORM " + form.wire;
    }

    /** SKIP: "current", "next" or "cancelled". */
    static String skip(String what) {
        return "SKIP " + what;
    }

    static String voip(int apps, boolean armed) {
        return "VOIP " + apps + " " + (armed ? "armed" : "off");
    }

    /**
     * The answer to COMMAND_WATCH. Times are wall-clock millis, 0 for never.
     * [voipList], [qualityBps], [form], [answering], [greetingBytes] and
     * [greetingSum] are the settings as this recorder holds them, each in the
     * form the app sends it (1.14), the greeting as 'GQ' tells it (greeting):
     * the app compares them with its own and sends again what differs, as a
     * send can fail - a lost Off left the recorder recording with JemRec off
     * until something else sent the mode (1.13.5's review, low 3).
     */
    static String watch(long since, boolean watching, boolean looperOk, int mode, boolean call, int events,
            long lastEvent, int offHooks, long lastOffHook, long recording, int voipApps, boolean voipArmed,
            boolean tracking, boolean answer, boolean greeting, String voipList, int qualityBps, String form,
            String answering, long greetingBytes, @Nullable String greetingSum) {
        return "WATCH " + WATCH_FORMAT
                + " since=" + since
                + " watching=" + (watching ? 1 : 0)
                + " looper=" + (looperOk ? "ok" : "stuck")
                + " mode=" + mode
                + " call=" + (call ? 1 : 0)
                + " events=" + events
                + " lastevent=" + lastEvent
                + " offhooks=" + offHooks
                + " lastoffhook=" + lastOffHook
                + " recording=" + recording
                + " voip=" + voipApps
                + " voiparmed=" + (voipArmed ? 1 : 0)
                + " tracking=" + (tracking ? 1 : 0)
                + " answer=" + (answer ? 1 : 0)
                + " greeting=" + (greeting ? 1 : 0)
                + " voipapps=" + voipList
                + " quality=" + qualityBps
                + " form=" + form
                + " answering=" + answering
                + " greetingbytes=" + greetingBytes
                + " greetingsum=" + (greetingSum == null ? "" : greetingSum);
    }

    /** DELETE: gone, or not. */
    static String deleted(boolean ok) {
        return ok ? "OK" : "NO";
    }

    static String answer(String settings) {
        return "ANSWER " + settings;
    }

    /** GO_AHEAD and HANDOVER: the machine's state after, or none without
     *  one. */
    static String go(@Nullable String state) {
        return state == null ? "GO none" : "GO " + state;
    }

    static String hand(@Nullable String state) {
        return state == null ? "HAND none" : "HAND " + state;
    }

    /**
     * GREETING: which greeting there is now - its length in bytes, 0 for
     * none, and its sum (Checks.sumOf), left out for none and where it could
     * not be read. Until 1.22 the length alone: a new greeting as long as the
     * old one, its sending failed, was taken for it and never sent again.
     */
    static String greeting(long bytes, @Nullable String sum) {
        return "GREETING " + bytes + (sum == null ? "" : " " + sum);
    }

    /** A take started, or not: the microphone is the greeting player's or
     *  another take's. */
    static String take(boolean recording) {
        return recording ? "TAKE recording" : "TAKE busy";
    }

    /** A take refused for a call that is up or being recorded (SideCapture,
     *  1.13.1): said apart from busy, so the app need not guess why. */
    static String takeDuringACall() {
        return "TAKE call";
    }

    /** A take stopped: its length in bytes. */
    static String taken(long bytes) {
        return "TAKE " + bytes;
    }

    /** DIAGNOSE 'C', the no-call checks. */
    static String diag(String perms, int inCallMusic, int screening, long greeting, String route, int sdk,
            int voice, String soc, String maker, String model) {
        return "DIAG 1"
                + " perms=" + perms
                + " incallmusic=" + inCallMusic
                + " screening=" + screening
                + " greeting=" + greeting
                + " route=" + route
                + " sdk=" + sdk
                + " voice=" + voice
                + " soc=" + word(soc)
                + " maker=" + word(maker)
                + " model=" + word(model);
    }

    /** DIAGNOSE 'A': "armed", or why not. */
    static String test(String outcome) {
        return "TEST " + outcome;
    }

    /** DIAGNOSE 'R': the last test call's signals, and the arming they are
     *  for (the app's id for it); [wifi] and [mixer], then [lost],
     *  [afterBeepMs] and [form] (1.15) last, as an app before them reads the
     *  line by its names and passes over one it does not know. */
    static String result(String state, int route, long realMs, long audioMs, int tone, int toneChunks, int mute,
            int voice, int played, long arming, int wifi, int mixer, int lost, long afterBeepMs, String form) {
        return "RESULT 1 state=" + state
                + " route=" + route
                + " realms=" + realMs
                + " audioms=" + audioMs
                + " tone=" + tone
                + " tonechunks=" + toneChunks
                + " mute=" + mute
                + " voice=" + voice
                + " played=" + played
                + " arming=" + arming
                + " wifi=" + wifi
                + " mixer=" + mixer
                + " lost=" + lost
                + " aftersound=" + afterBeepMs
                + " form=" + form;
    }

    /** DIAGNOSE 'F' and 'S': the carrier's no-reply forwarding. */
    static String fwd(String said) {
        return "FWD " + said;
    }

    /** DIAGNOSE 'P': "SIMS", then the default SIM, then each SIM - built a
     *  piece at a time, as Telecom answers. */
    static final String SIMS = "SIMS";

    /** [value]: the default SIM's id as a word, or empty when there is none. */
    static String simsDefault(String value) {
        return " default=" + value;
    }

    static String sim(String id, @Nullable String label) {
        return " " + word(id) + "|" + word(label == null ? "SIM" : label);
    }

    /** A value for a key=value line: no spaces, no '='. */
    static String word(@Nullable String value) {
        return value == null || value.isEmpty() ? "unknown" : value.replaceAll("[\\s=]+", "_");
    }

    /** One reply line, sent at once. */
    static void reply(OutputStream out, String line) throws IOException {
        out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    /**
     * [length] bytes from [in] to [out], through [buf]. A stream that ends
     * first throws an EOFException: its sender gone mid-send - JemRec killed
     * during a greeting's upload, megabytes that arrive in many reads - and
     * not the recorder's error (Commands.greeting).
     */
    static void copy(InputStream in, OutputStream out, int length, byte[] buf) throws IOException {
        int left = length;
        while (left > 0) {
            int n = in.read(buf, 0, Math.min(buf.length, left));
            if (n < 0) {
                throw new EOFException("cut short, " + left + " of " + length + " bytes missing");
            }
            out.write(buf, 0, n);
            left -= n;
        }
    }

    /** A length-prefixed UTF-8 name: two big-endian bytes, then that many bytes. */
    static String readName(InputStream stream) throws IOException {
        DataInputStream in = new DataInputStream(stream);
        int len = in.readUnsignedShort();
        if (len > 512) {
            throw new IOException("implausible name length " + len);
        }
        byte[] b = new byte[len];
        in.readFully(b);
        return new String(b, StandardCharsets.UTF_8);
    }
}
