package com.jemcik.jemrec.shell;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;

/**
 * What the app's Copy a report (Settings, Diagnostics) says about the last
 * call recorded: which way it was recorded and when that changed, how loud
 * each channel came out each way, the audio mode as it went, and what was
 * playing and capturing on the phone a moment in. Nothing about the call
 * itself: no number, no name, no sound.
 *
 * WHY. Phones carry calls in ways that only show on the phone. On a Galaxy
 * S23 a Wi-Fi call played through the mixer and the call capture heard
 * nothing (2026-10-24); on a Galaxy M34 a Wi-Fi call came out with its
 * owner's voice alone (issue #37, 2026-10-26), and nothing the reporter could
 * see said which way it had been recorded - the recorder's log, which does,
 * is out of reach without a computer, and replaced at its next start. This is
 * that log's part about one call, kept until the next, in words a user can
 * paste.
 *
 * Plain Java, like the daemon's other decisions, so the wording and the
 * arithmetic are tested off the phone; AudioScene reads the phone into it.
 * Every method is called from more than one thread - the encoder's (levels),
 * the call's mode watch (PhoneCapture), the main looper (scenes, the end) -
 * hence synchronized.
 */
final class CallReport {

    /** The channels of the two ways that take a copy of the call's audio:
     *  both put the sides there (Checks.stereo), so both say it alike. */
    private static final String COPY_LEFT = "left (you, the microphone)";
    private static final String COPY_RIGHT = "right (the other side, the copy)";

    /** The ways a call is recorded, and whose voice each channel holds. */
    enum Route {
        CALL_CAPTURE("the call capture (VOICE_CALL)", "left", "right"),
        /** The call capture asked for in mono (CallForm.MONO), put in both
         *  channels by the recorder: one level says it. */
        CALL_CAPTURE_MONO("the call capture in mono (VOICE_CALL, 16 kHz)", "both channels (mono)", null),
        PHONE_MIXER("the mixer: a copy of the call's audio, and the microphone", COPY_LEFT, COPY_RIGHT),
        MESSENGER("the messenger capture: a copy of the call's audio, and the microphone", COPY_LEFT, COPY_RIGHT);

        final String words;
        final String left;
        /** Null: one signal in both channels, said once. */
        final @Nullable String right;

        Route(String words, String left, @Nullable String right) {
            this.words = words;
            this.left = left;
            this.right = right;
        }

        /** Through the mixer: the copy and the microphone (Voip.Capture). */
        boolean mixer() {
            return this == PHONE_MIXER || this == MESSENGER;
        }

        /** The call capture's route for [form]. */
        static Route callCapture(CallForm form) {
            return form == CallForm.MONO ? CALL_CAPTURE_MONO : CALL_CAPTURE;
        }
    }

    /** A few looks around are plenty; a long call must not grow this. */
    static final int MAX_SCENES = 4;
    static final int MAX_NOTES = 20;
    /** Notes of where the call is heard, at most: past them a change is
     *  counted. A Bluetooth link dropping again and again would take the
     *  room the failures' notes need (review, 2026-12-12). */
    static final int MAX_ROUTE_NOTES = 6;
    /** Routes listed: a capture that reads once and dies, tried again every
     *  10 s, made one each try - ~360 an hour, unbounded (review round 10). */
    static final int MAX_SEGMENTS = 20;
    /** At least this share of a channel's samples exactly zero is worth
     *  saying: digital silence is "nothing reached it", not a quiet room. */
    private static final double ZEROS_WORTH_SAYING = 0.5;
    /**
     * At least this share of the frames with sound having the same sample in
     * both channels is one signal copied twice, not two sides: what a phone
     * gives when it opens the call capture in mono and Android copies it into
     * both channels. Issue #145's OnePlus (2026-11-27) gave its two channels
     * the same level, peak and share of zeros to the decimal, and only its
     * owner's voice; two sides apart, as on the Honor, are never this alike.
     */
    static final double ONE_SIGNAL_SHARE = 0.99;

    /** Whether [sound] frames with sound on either channel, [same] of them
     *  the same sample in both, are one signal copied twice: the report's
     *  rule, and CallSides' as the call goes. */
    static boolean oneSignal(long sound, long same) {
        return sound > 0 && same >= ONE_SIGNAL_SHARE * sound;
    }

    /** One stretch recorded one way, with its levels. */
    private static final class Segment {
        final long atMs;
        final Route route;
        final int mode;
        final double[] sumSquares = new double[2];
        final int[] peak = new int[2];
        final long[] zeros = new long[2];
        long frames;
        /** Frames with sound on either channel, and of them, those whose two
         *  samples are the same. */
        long sound;
        long sameSound;

        Segment(long atMs, Route route, int mode) {
            this.atMs = atMs;
            this.route = route;
            this.mode = mode;
        }
    }

    private final String call;
    private final String quality;
    private final LongSupplier clock;
    private final long startMs;
    private final List<Segment> segments = new ArrayList<>();
    /** Past [MAX_SEGMENTS]: where the recording goes now, not listed. */
    private @Nullable Segment overflow;
    private int segmentsLeftOut;
    private final List<String> scenes = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();
    private int notesLeftOut;
    /** The last note, as said, and how many times more it came in a row:
     *  a capture made anew every ten seconds for an hour said the same line
     *  360 times, the notes' room gone in three minutes (review, 2026-11-18). */
    private @Nullable String lastNote;
    private int lastNoteRepeats;
    private long endMs = -1;
    /** The user's side raised where it came quiet, if it was (MicLevel). */
    private @Nullable MicLevel level;
    /** The recording's raise as a whole, for its line. */
    private @Nullable Loudness loudness;
    /** Where the call was last heard, as heardThrough was told. */
    private int heard = NOT_ASKED;
    /** heardThrough's notes so far, and the changes past MAX_ROUTE_NOTES. */
    private int routeNotes;
    private int routeChangesLeftOut;

    /** [call]: what kind of call, in words - "a phone call, incoming".
     *  [quality]: the rate it is recorded at, in words - "32 kbps" (Quality).
     *  [clock]: milliseconds, SystemClock.elapsedRealtime on the phone. */
    CallReport(String call, String quality, LongSupplier clock) {
        this.call = call;
        this.quality = quality;
        this.clock = clock;
        this.startMs = clock.getAsLong();
    }

    /** From now on the recording comes [route]'s way; [mode] is the audio
     *  mode that decided it, -1 if none was read. */
    synchronized void route(Route route, int mode) {
        // A capture made anew that read nothing yet goes on the same way:
        // one segment, not a line of "no sound" each try.
        Segment last = current();
        if (last != null && last.frames == 0 && last.route == route && last.mode == mode) {
            return;
        }
        Segment next = new Segment(at(), route, mode);
        if (segments.size() < MAX_SEGMENTS) {
            segments.add(next);
        } else {
            overflow = next;
            segmentsLeftOut++;
        }
    }

    /** The way the recording comes now, null before any: Louder measures
     *  again from a move. */
    synchronized @Nullable Route way() {
        Segment seg = current();
        return seg == null ? null : seg.route;
    }

    /** The route the recording comes now: listed, or past the list. */
    private @Nullable Segment current() {
        if (overflow != null) {
            return overflow;
        }
        return segments.isEmpty() ? null : segments.get(segments.size() - 1);
    }

    /** Something worth knowing that the routes do not say: the mode
     *  changing, a switch Android refused, a microphone given back. */
    synchronized void note(String what) {
        if (what.equals(lastNote) && !notes.isEmpty() && notesLeftOut == 0) {
            lastNoteRepeats++;
            String first = notes.get(notes.size() - 1);
            int cut = first.indexOf(" (and ");
            notes.set(notes.size() - 1, (cut >= 0 ? first.substring(0, cut) : first)
                    + " (and " + lastNoteRepeats + " more, the last at " + time(at()) + ")");
            return;
        }
        lastNote = what;
        lastNoteRepeats = 0;
        if (notes.size() < MAX_NOTES) {
            notes.add(time(at()) + "  " + what);
        } else {
            notesLeftOut++;
        }
    }

    /** The recording's leveller of the user's side, for its line. */
    synchronized void levelled(MicLevel level) {
        this.level = level;
    }

    /** The recording's raise as a whole (Loudness), for its line. */
    synchronized void raised(Loudness loudness) {
        this.loudness = loudness;
    }

    /** Where the call is heard now ([type], an AudioDeviceInfo type, -1 for
     *  none): a note when it changes. Looked at five times a second (Voip.Capture),
     *  so a switch to the speaker and back is said with its time. */
    synchronized void heardThrough(int type) {
        if (type == heard) {
            return;
        }
        heard = type;
        if (routeNotes < MAX_ROUTE_NOTES) {
            routeNotes++;
            note("heard through " + device(type));
        } else {
            routeChangesLeftOut++;
        }
    }

    /** What was playing and capturing, read now: lines from player() and
     *  capture(). Whether the copy is armed: [copyArmed]. [heardThrough]:
     *  the device Android has the call's audio on (AudioDeviceInfo type),
     *  -1 for none, NOT_ASKED where it could not be asked. */
    synchronized void scene(int mode, boolean copyArmed, int heardThrough, List<String> playing,
                            List<String> capturing) {
        if (scenes.size() >= MAX_SCENES) {
            return;
        }
        StringBuilder s = new StringBuilder();
        s.append(time(at())).append("  audio mode ").append(mode)
                .append(copyArmed ? ", the copy armed" : ", the copy not armed");
        if (heardThrough != NOT_ASKED) {
            s.append(", heard through ").append(heardThrough == -1 ? "no device Android named" : device(heardThrough));
        }
        s.append('\n');
        appendList(s, "playing", playing);
        appendList(s, "capturing", capturing);
        scenes.add(s.toString());
    }

    private static void appendList(StringBuilder s, String what, List<String> lines) {
        String head = "         " + what + ": ";
        if (lines.isEmpty()) {
            s.append(head).append("nothing\n");
            return;
        }
        String indent = " ".repeat(head.length());
        for (int i = 0; i < lines.size(); i++) {
            s.append(i == 0 ? head : indent).append(lines.get(i)).append('\n');
        }
    }

    /** A chunk of the recording, interleaved stereo, into the current
     *  route's levels. Before any route: nothing to put it in. */
    synchronized void chunk(short[] pcm, int frames, int channels) {
        Segment seg = current();
        if (seg == null || channels < 2) {
            return;
        }
        for (int f = 0; f < frames; f++) {
            for (int c = 0; c < 2; c++) {
                int v = pcm[f * channels + c];
                seg.sumSquares[c] += (double) v * v;
                seg.peak[c] = Math.max(seg.peak[c], Math.abs(v));
                if (v == 0) {
                    seg.zeros[c]++;
                }
            }
            short left = pcm[f * channels];
            short right = pcm[f * channels + 1];
            if (left != 0 || right != 0) {
                seg.sound++;
                if (left == right) {
                    seg.sameSound++;
                }
            }
        }
        seg.frames += frames;
    }

    /** The recording stopped. */
    synchronized void ended() {
        if (endMs < 0) {
            endMs = clock.getAsLong();
        }
    }

    synchronized String text() {
        StringBuilder s = new StringBuilder();
        long end = endMs >= 0 ? endMs : clock.getAsLong();
        s.append("Last call: ").append(call).append(". ")
                .append(endMs >= 0 ? "Recorded for " : "Still being recorded, ")
                .append(String.format(Locale.US, "%.1f s", (end - startMs) / 1000.0))
                .append(" at ").append(quality)
                .append(endMs >= 0 ? ".\n" : " so far.\n");
        s.append("How it was recorded:\n");
        if (segments.isEmpty()) {
            s.append("  nothing was recorded\n");
        }
        for (Segment seg : segments) {
            s.append(time(seg.atMs)).append("  ").append(seg.route.words);
            if (seg.mode >= 0) {
                s.append(", audio mode ").append(seg.mode);
            }
            s.append('\n').append("         ");
            if (seg.frames == 0) {
                s.append("no sound reached the recording this way\n");
            } else if (seg.route.right == null) {
                s.append(seg.route.left).append(' ').append(level(seg, 0)).append('\n');
            } else {
                s.append(seg.route.left).append(' ').append(level(seg, 0)).append("; ")
                        .append(seg.route.right).append(' ').append(level(seg, 1)).append('\n');
                if (oneSignal(seg.sound, seg.sameSound)) {
                    s.append(String.format(Locale.US,
                            "         one signal in both channels: the same sample in each, %d%% of the sound\n",
                            seg.sameSound * 100 / seg.sound));
                }
            }
        }
        if (segmentsLeftOut > 0) {
            s.append("         and ").append(segmentsLeftOut).append(" more ways after these, not listed\n");
        }
        // Through the mixer, or on the call capture with the two sides
        // apart (CallSides): its blocks say it was fed.
        if (level != null && (throughMixer() || level.blocks() > 0)) {
            s.append(yourSide(level));
            s.append(theirSide(level));
            s.append(theirVoiceInYours(level));
            s.append(lineUp(level.lineUp()));
        }
        if (loudness != null) {
            s.append(louder(loudness));
        }
        if (!scenes.isEmpty()) {
            s.append("What was playing and capturing:\n");
            for (String scene : scenes) {
                s.append(scene);
            }
        }
        if (!notes.isEmpty()) {
            s.append("Along the way:\n");
            for (String note : notes) {
                s.append(note).append('\n');
            }
            if (notesLeftOut > 0) {
                s.append("         and ").append(notesLeftOut).append(" more\n");
            }
            if (routeChangesLeftOut > 0) {
                s.append("         and where it was heard changed ").append(routeChangesLeftOut)
                        .append(" times more\n");
            }
        }
        return s.toString().trim();
    }

    /** Whether any of the recording came through the mixer, where the user's
     *  side is the microphone and may have been raised. */
    private boolean throughMixer() {
        if (overflow != null && overflow.route.mixer()) {
            return true;
        }
        for (Segment seg : segments) {
            if (seg.route.mixer()) {
                return true;
            }
        }
        return false;
    }

    /** How the user's side was raised (MicLevel), in a line; the levels
     *  above are as recorded, after it. */
    static String yourSide(MicLevel level) {
        // One look: a call still on goes on changing it.
        synchronized (level) {
            if (level.blocks() == 0) {
                return ""; // the microphone gave nothing to raise: the lines above say why
            }
            // Each part whole, for LogLinesTest to hold quiet_side's reads to.
            StringBuilder s = new StringBuilder(level.maxGainDb() <= 0 ? "Your side: not raised"
                    : String.format(Locale.US, "Your side: raised by up to +%.1f dB, +%.1f dB on average while you spoke",
                            level.maxGainDb(), level.speechGainDb()));
            if (level.speechBlocks() == 0) {
                s.append("; no voice of yours heard with the other side quiet\n");
            } else {
                // How long it was heard alone, too: a copy of their side that
                // is never quiet leaves little of your voice to raise.
                s.append(String.format(Locale.US, "; your voice came in at %.1f dB, heard alone for %.1f s\n",
                        level.speechInDb(), level.speechSeconds()));
            }
            if (level.maxGainDb() > 0 && !level.theirsSounded()) {
                s.append("         nothing came from the other side, so the raise could not stand aside for"
                        + " their voice: any of it your microphone heard, as on speaker, was raised with yours\n");
            }
            return s.toString();
        }
    }

    /** How the other side was brought down to meet yours (MicLevel.balance),
     *  in a line; none if their side never sounded. */
    static String theirSide(MicLevel level) {
        synchronized (level) {
            if (level.theirBlocks() == 0) {
                return "";
            }
            // Each part whole, for LogLinesTest to hold quiet_side's reads to.
            return (level.maxCutDb() <= 0 ? "Their side: not brought down"
                    : String.format(Locale.US, "Their side: brought down by up to %.1f dB to meet yours, %.1f dB on average while they spoke",
                            level.maxCutDb(), level.theirCutDb()))
                    // Why it stopped short of yours, where it did.
                    + (level.cutAtMost() ? String.format(Locale.US, ", %.0f dB at most", MicLevel.MAX_CUT_DB) : "")
                    + (level.cutAtFloor() ? String.format(Locale.US, ", never under %.0f dB for a voice of yours"
                            + " the raise could not bring up", MicLevel.THEIRS_FLOOR_DBFS) : "")
                    + String.format(Locale.US, "; their voice came in at %.1f dB", level.theirsInDb())
                    // How loud your microphone came while they spoke: their
                    // voice on the speaker, or yours over theirs.
                    + (level.micWhileTheyTalkDb() <= -120 ? ""
                            : String.format(Locale.US, ", your microphone at %.1f dB while they spoke",
                                    level.micWhileTheyTalkDb()))
                    + "\n";
        }
    }

    /** How the recording was raised as a whole (Loudness), in a line; the
     *  levels above are before it. */
    static String louder(Loudness loudness) {
        synchronized (loudness) {
            if (loudness.frames() == 0) {
                return "";
            }
            double came = loudness.cameLufs();
            // Each part whole, for LogLinesTest to hold loud_enough's reads to.
            String in = Double.isNaN(came) ? "no sound to measure"
                    : String.format(Locale.US, "it came in at %.1f LUFS", came);
            if (loudness.maxGainDb() <= 0) {
                String why = Double.isNaN(came) ? ""
                        : came >= Loudness.TARGET_LUFS - 0.05 ? ", loud enough"
                        : loudness.heardSeconds() < Loudness.HEARD_S ? ", too little sound to measure"
                        // Under the target and heard long enough: its noise
                        // held it, already at QUIET_LUFS or over.
                        : ", its noise too loud to raise";
                return "Made louder: no; " + in + why + "\n";
            }
            // At the end the raise, not what the limiter takes off a peak.
            return String.format(Locale.US, "Made louder: by up to +%.1f dB as a whole, +%.1f dB at the end",
                    loudness.maxGainDb(), Math.max(0, loudness.gainNowDb()))
                    + "; " + in
                    + String.format(Locale.US, ", saved at %.1f LUFS", loudness.savedLufs())
                    // The last half-minute, or since the last move: where the
                    // raise stands now.
                    + (Double.isNaN(loudness.latelyLufs()) ? ""
                            : String.format(Locale.US, ", the last %.0f s at %.1f LUFS",
                                    loudness.latelySeconds(), loudness.latelyLufs()))
                    + (loudness.limitedShare() <= 0 ? ""
                            : String.format(Locale.US, "; peaks held under -2 dBTP in %.1f%% of it",
                                    100 * loudness.limitedShare()))
                    + "\n";
        }
    }

    /** How their voice coming back into your microphone, as on the
     *  speaker, was brought down (MicLevel.level), in a line; none if it was
     *  never learnt: under a second of their talk. After a route change the
     *  coupling is learnt anew: until it is, what was brought down before
     *  is said without it. */
    static String theirVoiceInYours(MicLevel level) {
        synchronized (level) {
            double coupling = level.couplingDb();
            if (level.blocks() == 0 || (Double.isNaN(coupling) && level.maxDuckDb() <= 0 && level.overSeconds() <= 0)) {
                return "";
            }
            // Each part whole, for LogLinesTest to hold speaker_leak's reads
            // to.
            return (level.maxDuckDb() <= 0 ? "Their voice in your microphone: not brought down"
                    : String.format(Locale.US, "Their voice in your microphone: brought down by up to %.1f dB,"
                            + " %.1f dB on average while they spoke", level.maxDuckDb(), level.duckDb()))
                    // Against their copy's loudest of each 150 ms, as the
                    // coupling is learnt. Your voice over theirs is in it
                    // too: whether it rose and fell with them says which it
                    // was.
                    + (Double.isNaN(coupling) ? ""
                            : String.format(Locale.US,
                                    "; your microphone %.1f dB %s the loudest of their side while they spoke",
                                    Math.abs(coupling), coupling <= 0 ? "under" : "over"))
                    + (Double.isNaN(level.followsR()) ? ""
                            : String.format(Locale.US, ", rising and falling with it at r %.2f (theirs from %.2f)",
                                    level.followsR(), MicLevel.FOLLOWS_R))
                    + String.format(Locale.US, "; you heard over them for %.1f s\n", level.overSeconds());
        }
    }

    /** Whether their side was lined up with their voice in your microphone
     *  (EchoLineUp), in a line; none if no search ran: their side never
     *  sounded for 2 s. */
    static String lineUp(EchoLineUp up) {
        String failure = up.failure();
        if (up.searched() == 0 && failure == null) {
            return "";
        }
        double ms = up.appliedMs();
        double to = up.targetMs();
        // Each part whole, for LogLinesTest to hold ear_echo's reads to.
        StringBuilder s = new StringBuilder("Lined up: ");
        if (ms != 0 && to == ms) {
            s.append(String.format(Locale.US, "%s side %.1f ms later, onto their voice in your microphone",
                    ms > 0 ? "their" : "your", Math.abs(ms)));
            if (up.upsideDown()) {
                s.append(" (upside down)");
            }
        } else if (ms != 0) {
            // Mid-move, or a move waiting for quiet: where it is and where to.
            s.append(String.format(Locale.US, "%s side %.1f ms later", ms > 0 ? "their" : "your", Math.abs(ms)));
            if (up.upsideDown()) {
                s.append(" (upside down)");
            }
            s.append(", going to ");
            s.append(to == 0 ? "none" : String.format(Locale.US, "%s side %.1f ms later",
                    to > 0 ? "their" : "your", Math.abs(to)));
            s.append(", waiting for a quiet moment");
        } else if (to != 0) {
            s.append(String.format(Locale.US, "nothing %s, %s side to go %.1f ms later, waiting for a quiet moment",
                    up.moves() > 0 ? "now" : "yet", to > 0 ? "their" : "your", Math.abs(to)));
        } else if (up.moves() > 0) {
            s.append("nothing now, the two as captured since the last change of route or capture");
        } else if (up.settles() > 0) {
            s.append("nothing, a lag found and settled on, then dropped by a change of route or capture"
                    + " before a quiet moment");
        } else if (up.found() > 0) {
            s.append("nothing, their voice found in your microphone 20 ms or more from their side,"
                    + " but not at one lag in " + EchoLineUp.AGREE + " of " + EchoLineUp.OF + " searches");
        } else if (up.searched() == 0) {
            s.append("nothing");
        } else {
            s.append("nothing, their voice not found in your microphone 20 ms or more from their side");
        }
        if (up.firstMovedS() >= 0) {
            s.append(String.format(Locale.US, ", first %.1f s into the mixer's capture", up.firstMovedS()));
        }
        if (up.moves() > 1) {
            s.append(String.format(Locale.US, ", moved %d times", up.moves()));
        }
        if (up.forced() > 0) {
            s.append(String.format(Locale.US, ", %d of them after 10 s with no quiet moment", up.forced()));
        }
        if (up.searched() > 0) {
            s.append(String.format(Locale.US, "; found in %d of %d searches", up.found(), up.searched()));
        }
        // Steady, the last where it was lined up: in the file within that of
        // their side (speaker_leak's ear call).
        if (!Double.isNaN(up.lastFoundMs())) {
            s.append(String.format(Locale.US, ", the last at %.1f ms", up.lastFoundMs()));
        }
        // Where nothing was moved, what the last search saw: a copy within
        // 20 ms over the rest is one voice with theirs (as on the speaker),
        // a weak peak far off is no echo found.
        LagSearch.Estimate last = up.lastSearch();
        if (ms == 0 && last != null) {
            s.append(String.format(Locale.US, "; the last search's best %.1f ms off at %.2f, %.1f times the rest,"
                    + " the closest copy %.1f ms off at %.2f", last.fine * 1000.0 / LagSearch.RATE, last.peak,
                    last.prominence, last.nearLag * 1000.0 / LagSearch.RATE, last.near));
        }
        if (failure != null) {
            s.append("; the search failed, none made after it: ").append(failure);
        }
        return s.append('\n').toString();
    }

    /** One channel of a stretch, as a level: digital silence said as such. */
    private static String level(Segment seg, int channel) {
        if (seg.zeros[channel] == seg.frames) {
            return "silent: every sample zero";
        }
        double rms = Math.sqrt(seg.sumSquares[channel] / seg.frames);
        String said = String.format(Locale.US, "%.1f dB (peak %.1f dB)", db(rms), db(seg.peak[channel]));
        double zeroShare = seg.zeros[channel] / (double) seg.frames;
        if (zeroShare >= ZEROS_WORTH_SAYING) {
            said += String.format(Locale.US, ", %d%% of it exact zeros", Math.round(zeroShare * 100));
        }
        return said;
    }

    /** Full scale, 32768, is 0 dB. */
    static double db(double level) {
        return level <= 0 ? -120 : 20 * Math.log10(level / 32768.0);
    }

    private long at() {
        return clock.getAsLong();
    }

    private String time(long atMs) {
        return String.format(Locale.US, "%7.1f s", (atMs - startMs) / 1000.0);
    }

    // --- one player or capture, in words --------------------------------------------

    /** A player, as AudioScene read it: whose [uid] ([who]), what for, how it
     *  may be captured, by what it plays, where to. -1: not known. */
    static String player(int uid, String who, int usage, int contentType, int capturePolicy, int playerType,
                         int flags, int device) {
        return "uid " + uid + " (" + who + "): " + usage(usage) + ", " + contentType(contentType)
                + "; " + capturePolicy(capturePolicy) + "; " + playerType(playerType)
                + (flags >= 0 ? String.format(Locale.US, "; flags 0x%x", flags) : "")
                + "; to " + device(device);
    }

    /** A capture: whose, from what source, whether Android silenced it, from
     *  where, and the format Android opened on the device for it against the
     *  one its app asked for (AudioRecordingConfiguration.getFormat and
     *  getClientFormat) - [opened] or [asked] null where Android said none.
     *  Issue #145's phone, asked for stereo, gave one signal in both
     *  channels: this says whether Android opened it in mono. */
    static String capture(int uid, String who, int source, boolean silenced, int device, @Nullable Format opened,
                          @Nullable Format asked) {
        String line = "uid " + uid + " (" + who + "): " + source(source) + "; "
                + (silenced ? "SILENCED" : "not silenced") + "; from " + device(device);
        if (opened == null) {
            return line;
        }
        line += "; opened " + opened.words();
        return asked == null || asked.equals(opened) ? line : line + ", asked " + asked.words();
    }

    /** A capture's sample rate and channel count, as Android names them. */
    static final class Format {
        final int rate;
        final int channels;

        Format(int rate, int channels) {
            this.rate = rate;
            this.channels = channels;
        }

        String words() {
            String c = channels == 1 ? "mono" : channels == 2 ? "stereo" : channels + " channels";
            return (rate > 0 ? rate + " Hz " : "") + c;
        }

        @Override
        public boolean equals(@Nullable Object o) {
            return o instanceof Format && ((Format) o).rate == rate && ((Format) o).channels == channels;
        }

        @Override
        public int hashCode() {
            return rate * 31 + channels;
        }
    }

    /** Heard through: not asked (CallReport.scene). */
    static final int NOT_ASKED = -2;

    /** Whose uid: the system's own by name, an app by its package. */
    static String who(int uid, int ownUid, String[] packages) {
        if (uid == ownUid) {
            return "the shell: this recorder";
        }
        switch (uid) {
            case 0: return "root";
            case 1000: return "system";
            case 1001: return "phone";
            case 1002: return "bluetooth";
            case 1041: return "audio server";
            case 1047: return "camera server";
            case 2000: return "shell";
            default: break;
        }
        if (uid < 0) {
            // Android 12 names no owner to the shell (Checks.someoneInCall).
            return "not named by Android";
        }
        if (packages.length == 0) {
            return uid < 10000 ? "a system uid" : "an app";
        }
        return packages.length == 1 ? packages[0] : packages[0] + " and " + (packages.length - 1) + " more";
    }

    // AudioAttributes.USAGE_*.
    static String usage(int usage) {
        switch (usage) {
            case 0: return "unknown use";
            case 1: return "media";
            case 2: return "voice call";
            case 3: return "call signalling";
            case 4: return "alarm";
            case 5: return "notification";
            case 6: return "ringtone";
            case 11: return "accessibility";
            case 12: return "navigation";
            case 13: return "system sounds";
            case 14: return "game";
            case 16: return "assistant";
            case 17: return "call assistant";
            default: return "usage " + usage;
        }
    }

    // AudioAttributes.CONTENT_TYPE_*.
    static String contentType(int type) {
        switch (type) {
            case 0: return "unknown content";
            case 1: return "speech";
            case 2: return "music";
            case 3: return "movie";
            case 4: return "sonification";
            default: return "content " + type;
        }
    }

    // AudioAttributes.ALLOW_CAPTURE_BY_*: the copy takes ALL and SYSTEM, never NONE.
    static String capturePolicy(int policy) {
        switch (policy) {
            case 1: return "any app may capture it";
            case 2: return "only the system may capture it";
            case 3: return "NOTHING may capture it";
            default: return "capture policy " + policy;
        }
    }

    // AudioPlaybackConfiguration.PLAYER_TYPE_* (hidden).
    static String playerType(int type) {
        switch (type) {
            case -1: return "player type unknown";
            case 1: return "AudioTrack";
            case 2: return "MediaPlayer";
            case 3: return "SoundPool";
            case 11: return "OpenSL ES";
            case 12: return "OpenSL ES (file)";
            case 13: return "AAudio";
            case 14: return "a hardware source";
            case 15: return "an external proxy";
            default: return "player type " + type;
        }
    }

    // MediaRecorder.AudioSource.*.
    static String source(int source) {
        switch (source) {
            case 0: return "default source";
            case 1: return "microphone";
            case 2: return "voice uplink";
            case 3: return "voice downlink";
            case 4: return "voice call";
            case 5: return "camcorder";
            case 6: return "voice recognition";
            case 7: return "voice communication";
            case 8: return "remote submix";
            case 9: return "unprocessed microphone";
            case 10: return "voice performance";
            case 1997: return "echo reference";
            case 1998: return "radio tuner";
            case 1999: return "hotword";
            default: return "source " + source;
        }
    }

    // AudioDeviceInfo.TYPE_*; -1 where Android named none.
    static String device(int type) {
        switch (type) {
            case -1: return "no device Android named";
            case 0: return "an unknown device";
            case 1: return "earpiece";
            case 2: return "speaker";
            case 3: return "wired headset";
            case 4: return "wired headphones";
            case 7: return "Bluetooth (call)";
            case 8: return "Bluetooth (media)";
            case 11: return "USB device";
            case 15: return "built-in microphone";
            case 18: return "telephony";
            case 22: return "USB headset";
            case 23: return "hearing aid";
            case 24: return "speaker (safe)";
            case 25: return "remote submix";
            case 26: return "Bluetooth LE headset";
            case 27: return "Bluetooth LE speaker";
            default: return "device " + type;
        }
    }
}
