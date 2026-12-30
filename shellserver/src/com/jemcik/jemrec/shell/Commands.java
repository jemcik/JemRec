package com.jemcik.jemrec.shell;

import com.genymobile.scrcpy.AsyncProcessor;
import com.genymobile.scrcpy.FakeContext;
import com.genymobile.scrcpy.audio.AudioCapture;
import com.genymobile.scrcpy.audio.AudioCodec;
import com.genymobile.scrcpy.audio.AudioEncoder;
import com.genymobile.scrcpy.device.Streamer;
import com.genymobile.scrcpy.util.Ln;

import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.telecom.TelecomManager;
import android.telephony.TelephonyManager;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The commands the app sends once the handshake has proved it, and the
 * reply to each (see LoopbackServer for the connection itself).
 */
final class Commands {

    private Commands() {
    }

    /** How long the main looper gets to run a posted no-op before it counts as stuck. */
    private static final long LOOPER_CHECK_MS = 1000L;

    static void run(Socket client) throws Exception {
        int command = client.getInputStream().read();
        if (command < 0) {
            // No command: the app stopped before it came (seen while the app
            // wrote it apart from its proof, until 1.14). Refused, as a value
            // byte that never came is (Wire.isOffOrOn), not called unknown.
            LoopbackServer.refuse(client, "no command after the proof (" + command + ")");
            return;
        }
        if (command == Wire.COMMAND_PING) {
            pong(client);
            return;
        }
        if (command == Wire.COMMAND_QUIT) {
            boolean busy;
            synchronized (Calls.LOCK) {
                // The app asks this to replace an older build, and will ask
                // again; the call is worth more than a prompt update.
                busy = Calls.busyLocked();
            }
            if (busy) {
                Wire.reply(client.getOutputStream(), Wire.BUSY);
                Ln.w("session: quit requested during a call, a fetch or a message settling, refused");
                return;
            }
            Wire.reply(client.getOutputStream(), Wire.BYE);
            Ln.i("session: quit requested, exiting");
            // Flushed and acknowledged first, so the app learns it worked
            // rather than seeing a dropped connection and having to guess.
            System.exit(0);
        }
        if (command == Wire.COMMAND_DEBUGGING_OFF) {
            int go = client.getInputStream().read();
            if (!Wire.isOffOrOn(go)) {
                // Only an explicit 1 switches debugging off: a byte that
                // never came reads as -1, and must not count as a go.
                LoopbackServer.refuse(client, "debugging off without a 0 or 1 (" + go + ")");
                return;
            }
            String reply;
            synchronized (Calls.LOCK) {
                if (go == 0 && DebuggingOff.switchingOff) {
                    reply = Wire.OFF_TOO_LATE;
                } else if (go == 0) {
                    DebuggingOff.goingOff = false;
                    reply = Wire.OFF_CANCELLED;
                } else {
                    DebuggingOff.goingOff = true;
                    reply = Calls.busyLocked() ? Wire.OFF_AFTER_CALL : Wire.OFF_NOW;
                }
            }
            Wire.reply(client.getOutputStream(), reply);
            Ln.i("session: debugging off - " + reply);
            if (go == 1) {
                DebuggingOff.goOffWhenFree();
            }
            return;
        }
        if (command == Wire.COMMAND_RECORD) {
            // Live capture straight to the socket. Calls no longer use this - the
            // daemon writes them to a file (see Calls.beginRecording) - but the app's
            // self-test still records a short clip this way to prove the HAL will
            // hand over voice-call audio at all.
            // Never beside a call's recording: on a OnePlus 12 a second voice
            // capture open beside one made the recording lose its owner's
            // side, with no error anywhere (CallVault, A/B on real calls,
            // 2026-08-23). Nor while a phone call is up unrecorded: Ask
            // first's Record, tapped during the test, would start the call's
            // capture beside it. Hung up on, the app reads nothing and says
            // a call keeps the capture (SelfTest). And a call that begins
            // while it runs ends it, its capture released, before the call's
            // own opens (SideCapture, Calls.beginRecording, 1.13.1): the app,
            // its stream cut short, says the same.
            SideCapture side = new SideCapture("the self-test's capture");
            if (!Calls.claimSideCapture(side)) {
                Ln.i("session: live capture refused: a call is being recorded or is up");
                return;
            }
            ParcelFileDescriptor pfd = null;
            AsyncProcessor recorder = null;
            try {
                // In the form phone calls are recorded in, as "the same path a
                // call takes" says (README, the Self-test).
                AudioCodec codec = RecordingSession.AUDIO_CODEC;
                CallForm form = CallForm.current;
                Ln.i("session: live capture, source=" + RecordingSession.AUDIO_SOURCE + " in " + form.wire
                        + " codec=" + codec);
                AudioCapture capture = new CallCapture(new java.util.concurrent.atomic.AtomicReference<>(form), null, null);
                capture.checkCompatibility();
                pfd = ParcelFileDescriptor.fromSocket(client);
                if (side.ended()) {
                    return;
                }
                Streamer streamer = new Streamer(pfd.getFileDescriptor(), codec, RecordingSession.SEND_CODEC_META, RecordingSession.SEND_FRAME_META);
                recorder = new AudioEncoder(capture, streamer, Quality.bitRate, null, null);
                CountDownLatch finished = new CountDownLatch(1);
                recorder.start(fatalError -> finished.countDown());
                side.stopWith(recorder::stop);
                finished.await();
            } finally {
                // The encoder ended - interrupted or not - and with it its
                // capture released, before the side says so: a call's
                // recording waits on that.
                if (recorder != null) {
                    stopAndJoin(recorder);
                }
                side.released();
                Calls.releaseSideCapture(side);
                if (pfd != null) {
                    Shell.closeQuietly(pfd);
                }
            }
            return;
        }
        if (command == Wire.COMMAND_LIST) {
            // Every recording still on disk, newest-relevant or not, one name per
            // line, and the one being written marked open (Checks.listReply).
            // The app fetches the finished ones to collect anything a crash or
            // a reboot left behind before it could be saved.
            File dir = new File(Paths.REC_DIR);
            java.util.List<String> lines = null;
            // Under the lock a recording starts under: its file is created
            // before it is the active one, and in between it looked finished.
            synchronized (Calls.LOCK) {
                File[] files = dir.listFiles((d, n) -> n.startsWith(Paths.REC_PREFIX) && n.endsWith(Paths.REC_SUFFIX));
                if (files != null) {
                    java.util.List<String> names = new java.util.ArrayList<>();
                    for (File f : files) {
                        names.add(f.getName());
                    }
                    lines = Checks.listReply(names, Calls.activeName());
                }
            }
            // A folder that could not be listed sends nothing, not even its
            // end: no "nothing pending" (review round 10), as a reply cut
            // off - this process ended mid-way - is none.
            OutputStream os = client.getOutputStream();
            int finished = 0;
            boolean open = false;
            if (lines != null) {
                for (String line : lines) {
                    os.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                    if (line.startsWith(Checks.LIST_OPEN)) {
                        open = true;
                    } else if (line.startsWith(Paths.REC_PREFIX)) {
                        finished++;
                    }
                }
            }
            os.flush();
            Ln.i("session: listed " + finished + " pending recording(s)" + (open ? " and one open" : ""));
            return;
        }
        if (command == Wire.COMMAND_SET_ENABLED) {
            int value = client.getInputStream().read();
            if (CallDecisions.isMode(value)) {
                Calls.recordingMode = value;
                Ln.i("session: recording mode = " + Calls.recordingMode);
            } else {
                // Not a mode. Keep the one in force rather than guess - and
                // never guess AUTOMATIC, which is what this used to do.
                Ln.w("session: ignoring unusable recording mode " + value + ", still " + Calls.recordingMode);
            }
            Wire.reply(client.getOutputStream(), Wire.mode(Calls.recordingMode));
            return;
        }
        if (command == Wire.COMMAND_START) {
            // The user said yes to the on-demand start-of-call prompt. Begin
            // recording the call in progress, from now.
            String name = null;
            // Locked against a call's end - see Calls.endCall.
            synchronized (Calls.LOCK) {
                if (CallDecisions.startOnDemand(Calls.callActive, Calls.recordingMode)) {
                    name = Calls.beginRecording(Calls.callIncoming, Calls.callVoipApp, Calls.callAppIncoming);
                }
            }
            if (name != null) {
                Ln.i("session: on-demand start -> " + name);
            } else {
                Ln.w("session: on-demand start refused (no call in progress, or it could not start)");
            }
            client.getOutputStream().write(((name != null ? name : "") + "\n").getBytes(StandardCharsets.UTF_8));
            client.getOutputStream().flush();
            return;
        }
        if (command == Wire.COMMAND_ALLOW_LISTENER) {
            Wire.reply(client.getOutputStream(), Wire.listener(Listener.allow()));
            return;
        }
        if (command == Wire.COMMAND_KEEP_PAIRED) {
            int value = client.getInputStream().read();
            boolean ok = value == 1 ? PairingTimeout.keep(Shield.GLOBALS, Paths.PAIRING_TIMEOUT, Shell.LOG)
                    : value == 0 && PairingTimeout.giveBack(Shield.GLOBALS, Paths.PAIRING_TIMEOUT, Shell.LOG);
            Wire.reply(client.getOutputStream(), Wire.pairing(ok));
            return;
        }
        if (command == Wire.COMMAND_WIRELESS_OFF) {
            String answer = WirelessOff.off(Shield.GLOBALS);
            Ln.i("session: Wireless debugging off after a start - " + answer);
            Wire.reply(client.getOutputStream(), answer);
            return;
        }
        if (command == Wire.COMMAND_DEVELOPER_OPTIONS) {
            Wire.reply(client.getOutputStream(),
                    Wire.developerOptions(Shield.GLOBALS.read("development_settings_enabled")));
            return;
        }
        if (command == Wire.COMMAND_USB_DEFAULT) {
            int value = client.getInputStream().read();
            // Asked outside the call's lock: a binder call to the system
            // server, which a call's start must not wait on. A call that
            // starts between the lock and the write could still be cut;
            // the app asks only at a tap on its home screen.
            Long functions = Platform.usbDefault();
            boolean telecomCall = value == UsbDefault.SET_NONE && Boolean.TRUE.equals(Platform.callInTelecom());
            String answer;
            synchronized (Calls.LOCK) {
                answer = UsbDefault.decide(value, functions, Calls.busyLocked(), telecomCall);
            }
            Wire.reply(client.getOutputStream(), answer);
            if (UsbDefault.logOnce(value, answer)) {
                Ln.i("usb: Default USB configuration asked (" + value + ") - " + answer);
            }
            if (Wire.USB_SETTING.equals(answer)) {
                // After the answer, flushed: Android may restart adbd for it,
                // and this process goes with adbd (UsbDefault).
                boolean taken = Platform.usbDefaultNone();
                Ln.i("usb: Default USB configuration set to none - " + (taken ? "taken" : "refused"));
            }
            return;
        }
        if (command == Wire.COMMAND_SET_QUALITY) {
            Quality.bitRate = Quality.from(Wire.readName(client.getInputStream()), Quality.bitRate);
            Ln.i("recording: quality " + Quality.words(Quality.bitRate) + " from the app");
            Wire.reply(client.getOutputStream(), Wire.quality(Quality.bitRate));
            return;
        }
        if (command == Wire.COMMAND_SET_CALL_FORM) {
            CallForm.current = CallForm.from(Wire.readName(client.getInputStream()), CallForm.current);
            Ln.i("recording: phone calls in " + CallForm.current.wire + " from the app");
            Wire.reply(client.getOutputStream(), Wire.callForm(CallForm.current));
            return;
        }
        if (command == Wire.COMMAND_APP_CALLS) {
            // Three counts, then when the app made them: eight bytes,
            // big-endian, its SystemClock.elapsedRealtime (Wire.COMMAND_APP_CALLS).
            java.io.DataInputStream in = new java.io.DataInputStream(client.getInputStream());
            int inFront = in.read();
            int ringing = in.read();
            int total = in.read();
            long madeAt;
            try {
                madeAt = in.readLong();
            } catch (java.io.EOFException e) {
                madeAt = -1L;
            }
            if (inFront >= 0 && ringing >= 0 && total >= 0 && madeAt >= 0) {
                // Never later than now: one clock, so only a stamp gone wrong.
                AppCallPicture.CURRENT.received(inFront, ringing, total,
                        Math.min(madeAt, SystemClock.elapsedRealtime()));
            }
            Wire.reply(client.getOutputStream(), Wire.appCalls(inFront, ringing, total));
            return;
        }
        if (command == Wire.COMMAND_SET_TRACKING) {
            int value = client.getInputStream().read();
            if (!Wire.isOffOrOn(value)) {
                // A byte that never came is no off: tracking stays as it is.
                LoopbackServer.refuse(client, "tracking without a 0 or 1 (" + value + ")");
                return;
            }
            Tracking.trackingOn = value == 1;
            Tracking.applyTracking();
            Wire.reply(client.getOutputStream(), Wire.track(Tracking.trackingOn));
            return;
        }
        if (command == Wire.COMMAND_SET_OVERLAY) {
            int value = client.getInputStream().read();
            boolean ok = Overlay.set(value, new Overlay.Op() {
                @Override
                public @Nullable String set(String mode) {
                    String said = Shell.runQuietly(Shell.CMD, "appops", "set", Main.APP_PACKAGE, Overlay.NAME, mode);
                    // Silent when it works, as Tracking's is.
                    if (said != null && !said.isEmpty()) {
                        Ln.w("overlay: Android said " + said.substring(0, Math.min(said.length(), 300)));
                    }
                    return said;
                }

                @Override
                public @Nullable String get() {
                    return Shell.read(Shell.CMD, "appops", "get", Main.APP_PACKAGE, Overlay.NAME);
                }
            });
            Wire.reply(client.getOutputStream(), Wire.overlay(ok));
            Ln.i("overlay: display over other apps asked (" + value + ") - " + (ok ? "as asked" : "not taken"));
            return;
        }
        if (command == Wire.COMMAND_SKIP) {
            int value = client.getInputStream().read();
            if (!Wire.isOffOrOn(value)) {
                // A byte that never came cancels no skip asked before it.
                LoopbackServer.refuse(client, "skip without a 0 or 1 (" + value + ")");
                return;
            }
            String what;
            synchronized (Calls.LOCK) {
                RecordingSession rec = Calls.activeRecording;
                CallDecisions.Skip skip = CallDecisions.skip(value, rec != null && rec.app == null,
                        rec == null ? 0 : SystemClock.elapsedRealtime() - rec.startedElapsed);
                if (skip == CallDecisions.Skip.CANCELLED) {
                    Calls.skipUntil = 0;
                    what = "cancelled";
                } else if (skip == CallDecisions.Skip.CURRENT && rec != null) {
                    // Dialling went off-hook before the app could say: stop
                    // it now, and leave nothing behind.
                    rec.stop();
                    Calls.activeRecording = null;
                    boolean gone = new File(Paths.REC_DIR, rec.name).delete();
                    Ln.i("recording: the rules leave this call out; stopped and deleted " + rec.name + " -> " + gone);
                    // The file named as dropped: the app heard of it at the
                    // call's start, and an end naming no file has it save the
                    // files it heard of - one gone here. On the Android 17
                    // AVD, 2026-11-29, it fetched it to find it gone, and
                    // logged it "collected already". Only once deleted: one
                    // still here is the app's to collect, and its saver then
                    // leaves out what the rules leave out.
                    if (gone) {
                        Wakes.wake(Wakes.ACTION_CALL_ENDED, rec.incoming, "", null, "--es", "dropped", rec.name);
                    } else {
                        Wakes.wake(Wakes.ACTION_CALL_ENDED, rec.incoming, "", null);
                    }
                    what = "current";
                } else {
                    Calls.skipUntil = SystemClock.elapsedRealtime() + CallDecisions.SKIP_VALID_MS;
                    what = "next";
                }
            }
            Wire.reply(client.getOutputStream(), Wire.skip(what));
            return;
        }
        if (command == Wire.COMMAND_SET_VOIP) {
            // The messenger apps whose calls to record, comma-separated.
            Set<String> apps = Voip.parse(Wire.readName(client.getInputStream()));
            CallWatch.configureVoip(apps);
            Wire.reply(client.getOutputStream(), Wire.voip(Voip.apps().size(), Voip.armed()));
            return;
        }
        if (command == Wire.COMMAND_WATCH) {
            Wire.reply(client.getOutputStream(), watchReport());
            return;
        }
        if (command == Wire.COMMAND_REPORT) {
            Wire.reply(client.getOutputStream(), Reports.reportText());
            return;
        }
        if (command == Wire.COMMAND_FETCH) {
            // Counted from the moment it is asked, not once the file is
            // found: a QUIT answered BUSY only while a fetch is counted, and
            // one arriving while this read the name or looked at the file
            // ended the recorder mid-fetch (review, 2026-11-18).
            Calls.fetches.incrementAndGet();
            try {
                fetch(client);
            } finally {
                Calls.fetches.decrementAndGet();
            }
            return;
        }
        if (command == Wire.COMMAND_DELETE) {
            String name = Wire.readName(client.getInputStream());
            File file = Paths.recFileFor(name);
            boolean ok = !name.equals(Calls.activeName()) && file != null && file.delete();
            Ln.i("session: delete " + name + " -> " + ok);
            Wire.reply(client.getOutputStream(), Wire.deleted(ok));
            return;
        }
        if (command == Wire.COMMAND_ANSWER_SETTINGS) {
            AnswerSettings settings = AnswerSettings.parse(Wire.readName(client.getInputStream()));
            AnswerMachine machine = Answering.answerMachine;
            if (machine == null) {
                Answering.answerSettings = settings;
                // A machine made meanwhile - the call watch starting, which
                // configures it from the settings it finds - may have found
                // the ones before these. Configured again on its thread from
                // what is stored when that runs, and not waited for: stored
                // already, these settings must not be left apart from the
                // machine by a hop given up on, and whatever order this and
                // another 'N' take, the last stored is the one it ends with.
                AnswerMachine made = Answering.answerMachine;
                android.os.Handler main = Platform.mainHandler;
                if (made != null && main != null) {
                    main.post(() -> {
                        AnswerSettings now = Answering.answerSettings;
                        made.configure(now.on, now.maxMessageSeconds * 1000L);
                    });
                }
            } else {
                // Taken with the machine's own, on its thread: a hop given
                // up on (Hop) takes none of it, where the route, and WATCH's
                // "answer=", changed while the machine stayed as it was.
                Answering.onMain(() -> {
                    Answering.answerSettings = settings;
                    machine.configure(settings.on, settings.maxMessageSeconds * 1000L);
                    return null;
                });
            }
            Ln.i("session: answering machine " + settings.wire());
            reply(client, Wire.answer(settings.wire()));
            return;
        }
        if (command == Wire.COMMAND_GO_AHEAD) {
            DataInputStream in = new DataInputStream(client.getInputStream());
            int delay = in.readInt();
            // When the app saw the ring: eight more bytes, sent since 0.17.
            // On the machine's clock as it comes: SystemClock.elapsedRealtime,
            // since boot, is the same clock in the app and here - and a
            // wall-clock step between the ring and now cannot move it.
            final long rang = in.readLong();
            // The beep after the greeting, since 1.22. The app is never older
            // than the recorder it started, so it always sends one.
            final boolean beep = Wire.isBeepWanted(in.read());
            AnswerMachine machine = Answering.answerMachine;
            if (machine == null) {
                reply(client, Wire.go(null));
                return;
            }
            String state = Answering.onMain(() -> {
                if (delay < 0) {
                    machine.cancelGoAhead();
                } else {
                    machine.goAhead(delay, rang, beep);
                }
                return machine.state().name();
            });
            reply(client, Wire.go(state));
            return;
        }
        if (command == Wire.COMMAND_HANDOVER) {
            int what = client.getInputStream().read();
            AnswerMachine machine = Answering.answerMachine;
            if (machine == null) {
                reply(client, Wire.hand(null));
                return;
            }
            String state = Answering.onMain(() -> {
                if (what == 'T') {
                    // The notification's Talk, or the app seeing a second call
                    // answered: the machine tells the app (AnswerEffects.callTaken).
                    machine.talk();
                } else if (what == 'H') {
                    machine.hangUpNow(AnswerMachine.EndedBy.USER);
                }
                return machine.state().name();
            });
            Ln.i("answer: hand-over '" + (char) what + "' -> " + state);
            reply(client, Wire.hand(state));
            return;
        }
        if (command == Wire.COMMAND_GREETING) {
            greeting(client);
            return;
        }
        if (command == Wire.COMMAND_DIAGNOSE) {
            diagnose(client);
            return;
        }
        Ln.w("session: unknown command " + command + ", closing");
    }

    /** FETCH: the finished recording a name asks for, length first, or GONE
     *  (counted in Calls.fetches by the caller, for QUIT's BUSY). */
    private static void fetch(Socket client) throws IOException {
        String name = Wire.readName(client.getInputStream());
        File file = Paths.recFileFor(name);
        if (name.equals(Calls.activeName())) {
            // Still being written: not to be collected - nor, by a
            // collector that then finds it empty, deleted. Its hang-up
            // brings it.
            Ln.w("session: fetch of the recording in progress, answering gone");
            client.getOutputStream().write(Wire.GONE.getBytes(StandardCharsets.US_ASCII));
            client.getOutputStream().flush();
            return;
        }
        if (file == null || !file.isFile()) {
            // Say so, in the slot the codec id would take. The app tells
            // "collected by another path already" from "the file was
            // empty" by it, and only the second is news for the user.
            Ln.w("session: fetch of unknown file '" + name + "', answering gone");
            client.getOutputStream().write(Wire.GONE.getBytes(StandardCharsets.US_ASCII));
            client.getOutputStream().flush();
            return;
        }
        long length = file.length();
        Ln.i("session: fetching " + name + " (" + length + " bytes)");
        try (FileInputStream in = new FileInputStream(file)) {
            OutputStream os = client.getOutputStream();
            // Its length first (Wire.fetchLength). The file is finished - not
            // the one being written (above) - so it no longer grows.
            os.write(Wire.fetchLength(length));
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
            }
            os.flush();
        }
    }

    /** [processor] stopped and its threads ended, an interrupt meanwhile
     *  kept for the caller rather than leaving them running. */
    private static void stopAndJoin(AsyncProcessor processor) {
        processor.stop();
        boolean interrupted = false;
        while (true) {
            try {
                processor.join();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void reply(Socket client, String line) throws IOException {
        Wire.reply(client.getOutputStream(), line);
    }

    /**
     * 'G': the greeting. 'Q' which one is here; 'R' and 'S' start and stop a take
     * from the microphone; 'T' the take, as four bytes of length and the PCM;
     * 'P' a new greeting, the same way in; 'D' deletes.
     */
    private static void greeting(Socket client) throws IOException {
        DataInputStream in = new DataInputStream(client.getInputStream());
        int what = in.read();
        switch (what) {
            case 'Q':
                reply(client, Greeting.reply());
                break;
            case 'R':
                reply(client, Greeting.startTake());
                break;
            case 'S':
                reply(client, Wire.taken(Greeting.stopTake()));
                break;
            case 'T':
                sendFile(client, Greeting.TAKE);
                break;
            case 'P':
                // A whole greeting over loopback takes a moment at most.
                client.setSoTimeout(30_000);
                try {
                    Greeting.put(in, in.readInt());
                } catch (java.io.EOFException e) {
                    // JemRec gone mid-upload, killed or closed: its end, in
                    // one line at info as a reset is (Checks.clientGone), and
                    // the greeting left as it was.
                    Ln.i("greeting: the upload ended early, nothing stored: " + e);
                    return;
                }
                reply(client, Greeting.reply());
                break;
            case 'D':
                Greeting.delete();
                reply(client, Greeting.reply());
                break;
            default:
                Ln.w("session: unknown greeting command " + what);
        }
    }

    private static void sendFile(Socket client, File file) throws IOException {
        OutputStream out = client.getOutputStream();
        if (!file.isFile()) {
            out.write(Wire.takeLength(0));
            out.flush();
            return;
        }
        out.write(Wire.takeLength((int) file.length()));
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        }
        out.flush();
    }

    /**
     * 'X': the answering machine's diagnostics - see the app's diagnostics
     * screen for what each answer means to the user.
     *   'C' stage one, no call: one line of key=value.
     *   'A' arm a test call: a byte (1 incoming, 0 outgoing), a name frame,
     *       the number to dial for an outgoing one, eight bytes, the app's
     *       id for this arming, which 'R' names its results with, and a byte,
     *       0 for no beep after the greeting.
     *   'R' the last test's signals.
     *   'F' the carrier's no-reply forwarding, as the network has it - slow.
     *   'S' a byte of seconds: lengthen it, keeping its number.
     */
    private static void diagnose(Socket client) throws Exception {
        DataInputStream in = new DataInputStream(client.getInputStream());
        int what = in.read();
        switch (what) {
            case 'C':
                reply(client, stageOne());
                break;
            case 'A': {
                boolean incoming = in.read() == 1;
                String number = Wire.readName(client.getInputStream());
                long arming = in.readLong();
                boolean beep = Wire.isBeepWanted(in.read());
                AnswerMachine machine = Answering.answerMachine;
                if (machine == null) {
                    reply(client, Wire.test("none"));
                    break;
                }
                // Before arming: an armed outgoing test takes the next call
                // this phone places, and a number that is not dialled leaves
                // that to be the user's own. Ending in '#' - *100# - or of two
                // digits, it is sent as a USSD code: no call, no off-hook.
                if (!incoming && (!number.matches("[0-9+*#]{3,32}") || number.endsWith("#"))) {
                    reply(client, Wire.test("bad-number"));
                    break;
                }
                // Never an emergency number - the app asks too. Telecom does
                // not place one for the shell but opens the dialer with it
                // (AOSP NewOutgoingCallIntentBroadcaster, read 2026-10-22),
                // and a Call there would be taken for the test's: the check
                // tone and the greeting, into an emergency call.
                if (!incoming && AnswerTest.mayBeEmergencyNumber(number)) {
                    reply(client, Wire.test("emergency"));
                    break;
                }
                // The test plays the greeting this process has: without one,
                // a caller is answered and hung up on, and the route blamed.
                if (!Greeting.present()) {
                    reply(client, Wire.test("no-greeting"));
                    break;
                }
                // On the machine's own thread, all of it: a test call still
                // up - its ring armed, or its call answered - would have its
                // results written over by the new test's, and be ended; asked
                // there, a ring for it coming in meanwhile is not missed. The
                // results reset with the arming: a hop given up on (Hop) arms
                // nothing, and leaves the last test's results as they were -
                // not "armed" for a test that never was.
                Boolean armed = Answering.onMain(() -> {
                    if (machine.testing()) {
                        return false;
                    }
                    AnswerTest.testArming = arming;
                    AnswerTest.testState = "armed";
                    AnswerTest.testRoute = -1;
                    AnswerTest.testRealMs = 0;
                    AnswerTest.testAudioMs = 0;
                    AnswerTest.testToneRun = 0;
                    AnswerTest.testToneBest = 0;
                    AnswerTest.testMuteHeld = -1;
                    AnswerTest.testVoice = -1;
                    AnswerTest.testWifi = -1;
                    AnswerTest.testMixer = -1;
                    AnswerTest.testChecked = false;
                    AnswerTest.testPlayed = -1;
                    AnswerTest.testLost = -1;
                    AnswerTest.testAfterBeepMs = -1;
                    AnswerTest.testForm = "none";
                    machine.armTest(incoming, incoming ? AnswerTest.TEST_INCOMING_WINDOW_MS
                            : AnswerTest.TEST_OUTGOING_WINDOW_MS, beep);
                    return true;
                });
                if (!Boolean.TRUE.equals(armed)) {
                    reply(client, Wire.test("busy"));
                    break;
                }
                // Answered before an outgoing test's call is placed: placing
                // it may take up to Shell.RUN_CAP_MS, and the app waited on it
                // for the answer - and, given up on, could not tell an arming
                // that took from one that did not.
                reply(client, Wire.test("armed"));
                if (!incoming) {
                    // `cmd activity`, what the `am` script runs (Child).
                    Shell.runQuietly(Shell.CMD, "activity", "start", "-a", "android.intent.action.CALL",
                            "-d", "tel:" + number.replace("#", "%23"));
                }
                break;
            }
            case 'R':
                reply(client, Wire.result(
                        CallDecisions.testStateToSay(AnswerTest.testState, AnswerTest.readingsInFlight.get()),
                        AnswerTest.testRoute, AnswerTest.testRealMs,
                        AnswerTest.testAudioMs, AnswerTest.testToneBest >= AnswerTest.TONE_CHUNKS ? 1 : 0,
                        AnswerTest.testToneBest, AnswerTest.testMuteHeld, AnswerTest.testVoice,
                        AnswerTest.testPlayed, AnswerTest.testArming, AnswerTest.testWifi,
                        AnswerTest.testMixer, AnswerTest.testLost, AnswerTest.testAfterBeepMs,
                        AnswerTest.testForm));
                break;
            case 'F': {
                client.setSoTimeout(60_000);
                TelephonyManager telephony = Platform.phone;
                reply(client, Wire.fwd(telephony == null
                        ? "error no-telephony" : Forwarding.readNoReply(telephony)));
                break;
            }
            case 'P':
                reply(client, sims());
                break;
            case 'S': {
                int seconds = in.read();
                if (seconds < 5 || seconds > 30) {
                    reply(client, Wire.fwd("error bad-seconds"));
                    break;
                }
                client.setSoTimeout(90_000);
                TelephonyManager telephony = Platform.phone;
                reply(client, Wire.fwd(telephony == null
                        ? "error no-telephony" : Forwarding.setNoReply(telephony, seconds)));
                break;
            }
            default:
                Ln.w("session: unknown diagnostics command " + what);
        }
    }

    /** The no-call checks, as one line. */
    private static String stageOne() {
        java.util.List<String> missing = new java.util.ArrayList<>();
        try {
            android.content.pm.PackageManager pm = FakeContext.get().getPackageManager();
            for (String permission : new String[]{
                    "android.permission.MODIFY_PHONE_STATE",
                    "android.permission.ANSWER_PHONE_CALLS",
                    "android.permission.MODIFY_AUDIO_SETTINGS",
                    "android.permission.READ_CALL_LOG",
                    "android.permission.RECORD_AUDIO"}) {
                if (pm.checkPermission(permission, "com.android.shell")
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    missing.add(permission.substring(permission.lastIndexOf('.') + 1));
                }
            }
        } catch (Throwable t) {
            missing.add("unknown");
        }
        if (!Answering.muteReady) {
            // Not a permission, but as final: no mute, no answering.
            missing.add("mute");
        }
        AudioManager audioNow = Platform.callAudio;
        try {
            // What a ring is refused on when it cannot be read: a phone where
            // it always throws would refuse every call, checks passed or not.
            if (audioNow == null) {
                throw new IllegalStateException("the call watch is not up");
            }
            Voip.someoneInCall(audioNow);
        } catch (Throwable t) {
            missing.add("calls");
        }
        String perms = missing.isEmpty() ? "ok" : String.join(",", missing);
        int inCallMusic = Checks.inCallMusic(Shell.dump("media.audio_policy"));
        boolean interceptable = Platform.pstnCallAudioInterceptable(Platform.callAudio);
        long greeting = Greeting.present() ? Greeting.FILE.length() : 0;
        String route = Answering.answerSettings.route;
        int voice = -1;
        TelephonyManager phoneNow = Platform.phone;
        try {
            if (phoneNow != null) {
                voice = phoneNow.getVoiceNetworkType();
            }
        } catch (Throwable ignored) {
            // unknown
        }
        return Wire.diag(perms, inCallMusic, interceptable ? 1 : 0, greeting, route, Build.VERSION.SDK_INT, voice,
                Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : Build.HARDWARE, Build.MANUFACTURER, Build.MODEL);
    }

    /**
     * The phone's SIMs as Telecom has them, for the app's "Answer on" choice:
     * "SIMS default=<id> <id>|<label> ...". Listing them takes READ_PHONE_STATE,
     * which the app does not hold and should not ask for to fill one row.
     */
    private static String sims() {
        StringBuilder line = new StringBuilder(Wire.SIMS);
        TelecomManager telecom = Platform.telecom;
        if (telecom == null) {
            Ln.w("answer: could not list the SIMs: no telecom");
            return line.toString();
        }
        try {
            android.telecom.PhoneAccountHandle preferred = telecom.getDefaultOutgoingPhoneAccount("tel");
            line.append(Wire.simsDefault(preferred == null ? "" : Wire.word(preferred.getId())));
            for (android.telecom.PhoneAccountHandle handle : telecom.getCallCapablePhoneAccounts()) {
                android.telecom.PhoneAccount account = telecom.getPhoneAccount(handle);
                CharSequence label = account == null ? null : account.getLabel();
                line.append(Wire.sim(handle.getId(), label == null ? null : label.toString()));
            }
        } catch (Throwable t) {
            Ln.w("answer: could not list the SIMs: " + t);
        }
        return line.toString();
    }

    static void pong(Socket client) throws IOException {
        LoopbackServer.pings.incrementAndGet();
        Wire.reply(client.getOutputStream(), Wire.pong(Main.BUILD));
    }

    /** The answer to Wire.COMMAND_WATCH. Times are wall-clock millis, 0 for never. */
    private static String watchReport() {
        RecordingSession rec = Calls.activeRecording;
        return Wire.watch(Main.STARTED_AT, CallWatch.watching, looperResponds(), Calls.recordingMode,
                Calls.callActive, CallWatch.callEvents.get(), CallWatch.lastCallEventAt, CallWatch.offHooks.get(),
                CallWatch.lastOffHookAt, rec == null ? 0 : rec.startedAt, Voip.apps().size(), Voip.armed(),
                Tracking.trackingOn, Answering.answerSettings.on, Greeting.present(),
                String.join(",", Voip.apps()), Quality.bitRate, CallForm.current.wire,
                Answering.answerSettings.wire(), Greeting.present() ? Greeting.FILE.length() : 0,
                Greeting.present() ? Checks.sumOf(Greeting.FILE) : null);
    }

    /**
     * Whether the main looper still runs what is posted to it. Call events and
     * the end-of-call handling all run there, so a looper that does not is a
     * daemon that has stopped handling calls, however well it answers pings -
     * those are served on other threads.
     */
    private static boolean looperResponds() {
        CountDownLatch ran = new CountDownLatch(1);
        new Handler(Looper.getMainLooper()).post(ran::countDown);
        try {
            return ran.await(LOOPER_CHECK_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

}
