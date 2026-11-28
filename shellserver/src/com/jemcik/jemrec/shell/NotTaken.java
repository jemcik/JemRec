package com.jemcik.jemrec.shell;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Why a call in a switched-on messenger was not recorded, for Copy a report
 * (Reports): the last time a switched-on app looked to be in a call that the
 * recorder did not take, what was playing and capturing then, and which part
 * of the rule it missed.
 *
 * WHY. The recorder takes a messenger call when the phone is in
 * communication mode and a switched-on app both plays voice-call audio and
 * captures (Voip.callingUids). An app that plays its call as media, or never
 * sets the mode, is never taken - and until 1.12 all that left was a line in
 * the recorder's log, which no user can reach. CallVault's #80 (LINE on
 * HyperOS 3, 2026-11-13) was answered the same way: a report of who played
 * and who captured. The apps of 1.12 were read from their APKs, not run here
 * (ARCHITECTURE, Messenger calls), and some of them do exactly this: imo on
 * one Bluetooth route, imo Lite when its engine asks, Zoom with Original
 * sound.
 *
 * WHEN. A call plays the other side and captures this one: a switched-on
 * app doing both, whatever it plays and in any audio mode, for [AFTER_MS],
 * with no call taken. Not a voice message played at the ear (nothing
 * captured), nor one being recorded (nothing played), nor an app dialling
 * in silence: any of them would replace the record that matters with one
 * that does not. And if the recorder takes the call after all in the same
 * stretch - an app that plays its ringback as media, then the call as call
 * audio - the record goes (Reports.dropNotTaken).
 *
 * Plain Java, like CallReport, so the rule and the words are tested off the
 * phone; AudioScene reads the phone into it.
 */
final class NotTaken {

    /** How long it has to look like a call first: a glance at a voice
     *  message is shorter, and the recorder takes a real call well within it
     *  (the Watch ticks every 500 ms in communication mode). */
    static final long AFTER_MS = 3_000L;

    /** Android's AudioManager.MODE_IN_COMMUNICATION and
     *  AudioAttributes.USAGE_VOICE_COMMUNICATION, here as numbers: plain Java. */
    static final int MODE_IN_COMMUNICATION = 3;
    static final int USAGE_VOICE_COMMUNICATION = 2;

    private NotTaken() {
    }

    /** A player as the rule sees it: whose, what for, and whether it is
     *  playing - Android lists idle, paused and stopped players too, and an
     *  app holding one while it records a voice message is in no call. */
    static final class Player {
        final int uid;
        final int usage;
        final boolean started;
        final String line;

        /** [line]: CallReport.player's words for it. [started]: Android
         *  says it plays, or does not say. */
        Player(int uid, int usage, boolean started, String line) {
            this.uid = uid;
            this.usage = usage;
            this.started = started;
            this.line = line;
        }
    }

    /** A capture as the rule sees it: whose. */
    static final class Capture {
        final int uid;
        final String line;

        /** [line]: CallReport.capture's words for it. */
        Capture(int uid, String line) {
            this.uid = uid;
            this.line = line;
        }
    }

    /** Which app a uid is, for the rule: a switched-on package under it, or null. */
    interface Apps {
        @Nullable String switchedOn(int uid);
    }

    /**
     * Whether it looks like a call in a switched-on app: such an app both
     * capturing and playing something, in any audio mode.
     */
    static boolean callLike(List<Player> players, List<Capture> captures, Apps apps) {
        return !suspects(players, captures, apps).isEmpty();
    }

    /** The switched-on apps that look to be in a call, by package. */
    private static Set<String> suspects(List<Player> players, List<Capture> captures, Apps apps) {
        Set<String> found = new LinkedHashSet<>();
        for (Capture c : captures) {
            String app = apps.switchedOn(c.uid);
            if (app != null && plays(players, c.uid)) {
                found.add(app);
            }
        }
        return found;
    }

    private static boolean plays(List<Player> players, int uid) {
        for (Player p : players) {
            if (p.uid == uid && p.started) {
                return true;
            }
        }
        return false;
    }

    /**
     * Why each app that looked to be in a call was not taken: the part of
     * the rule it missed, in words. Empty if none looks to be in one.
     */
    static List<String> why(int mode, List<Player> players, List<Capture> captures, Apps apps) {
        List<String> reasons = new ArrayList<>();
        for (String app : suspects(players, captures, apps)) {
            Set<Integer> uids = new LinkedHashSet<>();
            for (Capture c : captures) {
                if (app.equals(apps.switchedOn(c.uid))) {
                    uids.add(c.uid);
                }
            }
            boolean callAudio = false;
            Set<String> other = new LinkedHashSet<>();
            for (Player p : players) {
                if (p.started && uids.contains(p.uid)) {
                    if (p.usage == USAGE_VOICE_COMMUNICATION) {
                        callAudio = true;
                    } else {
                        other.add(CallReport.usage(p.usage));
                    }
                }
            }
            reasons.add(reason(app, mode, callAudio, other));
        }
        return reasons;
    }

    /** One app's reason, from what it played and the mode. */
    static String reason(String app, int mode, boolean callAudio, Set<String> otherUses) {
        boolean communication = mode == MODE_IN_COMMUNICATION;
        if (callAudio && !communication) {
            return app + " played call audio and captured, but the phone was not in a call's audio mode "
                    + "(mode " + mode + "), which a call needs";
        }
        if (callAudio) {
            // In communication mode, playing call audio and capturing: the
            // rule's own case. Only a look between two ticks sees it.
            return app + " was in a call by the rule, and the recorder did not take it";
        }
        return app + " captured and played only " + String.join(", ", otherUses)
                + ", not call audio, which is all the recorder copies"
                + (communication ? "" : "; the phone was not in a call's audio mode either (mode " + mode + ")");
    }

    /** The words for Copy a report: when, [agoMs] before it is asked for,
     *  then [body]. Kept apart because the record outlives the look. */
    static String text(long agoMs, String body) {
        return "Last call not recorded: " + ago(agoMs) + ".\n" + body;
    }

    /** What was seen: the reasons from [why], then the scene's lines as
     *  CallReport words them. */
    static String body(int mode, List<String> reasons, List<Player> players, List<Capture> captures) {
        StringBuilder s = new StringBuilder();
        for (String reason : reasons) {
            s.append("  ").append(reason).append('\n');
        }
        s.append("  audio mode ").append(mode).append('\n');
        List<String> playing = new ArrayList<>();
        for (Player p : players) {
            playing.add(p.line);
        }
        List<String> capturing = new ArrayList<>();
        for (Capture c : captures) {
            capturing.add(c.line);
        }
        list(s, "playing", playing);
        list(s, "capturing", capturing);
        return s.toString();
    }

    private static void list(StringBuilder s, String what, List<String> lines) {
        String head = "  " + what + ": ";
        if (lines.isEmpty()) {
            s.append(head).append("nothing\n");
            return;
        }
        String indent = " ".repeat(head.length());
        for (int i = 0; i < lines.size(); i++) {
            s.append(i == 0 ? head : indent).append(lines.get(i)).append('\n');
        }
    }

    /** "12 min ago", in the coarsest unit that is not zero. */
    static String ago(long ms) {
        long s = Math.max(0, ms) / 1000;
        if (s < 60) {
            return s + " s ago";
        }
        if (s < 3600) {
            return (s / 60) + " min ago";
        }
        if (s < 48 * 3600) {
            return String.format(Locale.US, "%d h %d min ago", s / 3600, (s % 3600) / 60);
        }
        return (s / 86400) + " days ago";
    }
}
