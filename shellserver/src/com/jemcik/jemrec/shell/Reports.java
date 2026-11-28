package com.jemcik.jemrec.shell;

import com.genymobile.scrcpy.util.Ln;

import android.media.AudioManager;

import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The last call's report, for Copy a report in the app's Diagnostics (see
 * CallReport): the looks into what plays during a call, and the report kept
 * in a file once its recording stops, so a recorder started since still has
 * it. With it, the last call in a switched-on messenger that was not taken
 * (NotTaken), kept the same way.
 */
final class Reports {

    private Reports() {
    }

    static volatile @Nullable CallReport lastReport;
    /** Its own thread for the looks: they ask Android for several lists,
     *  and the main looper has the calls to follow. Posted there, the first
     *  look of a call on the Android 17 emulator came five seconds late, once
     *  in four calls (2026-10-27). */
    private static final ScheduledExecutorService LOOKS = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "jemrec-report");
        t.setDaemon(true);
        return t;
    });

    /** A look into [report] a moment from now, on the looks' own thread.
     *  Nothing waits on it: AudioScene says in the report what went wrong. */
    @SuppressWarnings("FutureReturnValueIgnored")
    static void lookSoon(CallReport report) {
        LOOKS.schedule(() -> lookAround(report), PhoneCapture.LOOK_AFTER_MS, TimeUnit.MILLISECONDS);
    }

    /** What is playing and capturing, into [report], while its call is
     *  still the one recorded. */
    static void lookAround(CallReport report) {
        AudioManager audio = Platform.callAudio;
        RecordingSession rec = Calls.activeRecording;
        if (audio != null && rec != null && rec.report == report) {
            AudioScene.lookInto(report, audio);
        }
    }

    static void keepReport(CallReport report) {
        try (FileOutputStream file = new FileOutputStream(Paths.REPORT_FILE)) {
            // With the build that recorded it: read back by a recorder
            // updated since, the header's build is not this call's.
            file.write(("Recorded by build " + Main.BUILD + "\n" + report.text()).getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) {
            Ln.w("report: could not keep the last call's report: " + t);
        }
    }

    /** The answer to Wire.COMMAND_REPORT: this recorder's build, then the call in
     *  memory, or the one kept, then the last call not taken, if any. */
    static String reportText() {
        String last = lastCallText();
        String notTaken = notTakenText();
        return "Recorder: build " + Main.BUILD + "\n" + last
                + (notTaken == null ? "" : (last.endsWith("\n") ? "" : "\n") + notTaken);
    }

    /**
     * A look at a call in a switched-on messenger that the recorder is not
     * taking (NotTaken), on the looks' own thread: what plays and captures,
     * and why the rule missed it - kept for Copy a report, and in a file.
     * Nothing if a call is being recorded by then, or nothing looks like one.
     */
    static void lookNotTaken(AudioManager audio, NotTaken.Apps apps, long stretch) {
        LOOKS.execute(() -> {
            if (Calls.activeRecording != null) {
                return;
            }
            try {
                AudioScene.Look look = AudioScene.look(audio);
                java.util.List<String> why = NotTaken.why(look.mode, look.players, look.captures, apps);
                if (why.isEmpty()) {
                    return;
                }
                String body = NotTaken.body(look.mode, why, look.players, look.captures);
                long at = System.currentTimeMillis();
                notTaken = new Seen(at, body, stretch);
                Ln.i("voip: a call not taken: " + String.join("; ", why));
                try (FileOutputStream file = new FileOutputStream(Paths.NOT_TAKEN_FILE)) {
                    file.write((at + "\n" + body).getBytes(StandardCharsets.UTF_8));
                }
            } catch (Throwable t) {
                Ln.w("report: could not look at a call not taken: " + t);
            }
        });
    }

    /** The look at [stretch] was the start of a call taken after all: it
     *  goes, on the looks' thread, so after that look's write - and only if
     *  that look wrote one, never an earlier record (review round 1: a look
     *  that found nothing, or ran during a phone call, left the older one). */
    static void dropNotTaken(long stretch) {
        LOOKS.execute(() -> {
            Seen seen = notTaken;
            if (seen == null || seen.stretch != stretch) {
                return;
            }
            notTaken = null;
            if (Paths.NOT_TAKEN_FILE.exists() && !Paths.NOT_TAKEN_FILE.delete()) {
                Ln.w("report: could not drop the look at a call taken after all");
            }
            Ln.i("voip: the call not taken was taken after all; its look dropped");
        });
    }

    /** The last call not taken: when it was seen (wall clock), and what was;
     *  one value, so a reader never pairs one look's time with another's. */
    private static final class Seen {
        final long at;
        final String body;
        /** The watch's stretch it was seen in (Voip.Watch.callLikeSince). */
        final long stretch;

        Seen(long at, String body, long stretch) {
            this.at = at;
            this.body = body;
            this.stretch = stretch;
        }
    }

    private static volatile @Nullable Seen notTaken;

    /** The last call not taken, in memory or kept; null if none. */
    private static @Nullable String notTakenText() {
        Seen seen = notTaken;
        long at;
        String body;
        if (seen != null) {
            at = seen.at;
            body = seen.body;
        } else {
            try {
                String kept = new String(java.nio.file.Files.readAllBytes(Paths.NOT_TAKEN_FILE.toPath()),
                        StandardCharsets.UTF_8);
                int cut = kept.indexOf('\n');
                if (cut <= 0) {
                    return null;
                }
                at = Long.parseLong(kept.substring(0, cut).trim());
                body = kept.substring(cut + 1);
            } catch (Throwable ignored) {
                return null;
            }
        }
        return NotTaken.text(System.currentTimeMillis() - at, body);
    }

    private static String lastCallText() {
        CallReport report = lastReport;
        if (report != null) {
            return report.text();
        }
        try {
            String kept = new String(java.nio.file.Files.readAllBytes(Paths.REPORT_FILE.toPath()), StandardCharsets.UTF_8);
            if (!kept.isEmpty()) {
                return kept;
            }
        } catch (Throwable ignored) {
            // None kept: said below.
        }
        return "Last call: none recorded yet.";
    }
}
