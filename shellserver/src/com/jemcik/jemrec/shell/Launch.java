package com.jemcik.jemrec.shell;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * How a recorder is started: the environment its settings ride in - each
 * read as Main reads it at the start, and written so the read gives it back
 * - and the shell line that starts it. The app's launch (DaemonLauncher)
 * writes the same names; a recorder writes them for the copy of itself it
 * starts after Android's framework restarts (FrameworkWatch), with the
 * settings as they are then, not as at its own launch: six commands change
 * them while it runs (Wire).
 *
 * In the environment, not the arguments: a process's arguments stay in
 * /proc/<pid>/cmdline for as long as it runs - days, for a recorder - and
 * the token is what proves a connection is the app's (DaemonLauncher says
 * more). The wakes still carry it as an extra on `cmd activity`'s command
 * line (Wakes), for the moment that tool runs: no app sees it there either,
 * as Android mounts /proc hidepid=2, every uid's processes hidden from the
 * others (AOSP system/core init/first_stage_init.cpp, android12-release).
 *
 * Plain Java: LaunchTest holds each read to undo its write, and the app's
 * LaunchEnvironmentTest holds these names and this class's name to the
 * app's launch line, so the two cannot drift.
 */
final class Launch {

    private Launch() {
    }

    static final String TOKEN_ENV = "JEMREC_TOKEN";
    static final String MODE_ENV = "JEMREC_MODE";
    static final String VOIP_ENV = "JEMREC_VOIP";
    static final String TRACK_ENV = "JEMREC_TRACK";
    static final String ANSWER_ENV = "JEMREC_ANSWER";
    static final String QUALITY_ENV = "JEMREC_QUALITY";
    static final String CALL_FORM_ENV = "JEMREC_CALL_FORM";

    /**
     * Written by a recorder only, for the copy of itself it starts after
     * Android's framework restarted, when its answering machine was taking
     * a message (FrameworkWatch): the fresh one mutes the microphone again
     * and hangs that call up (Answering.cutMessageStart). Not an `_ENV`
     * name: those LaunchEnvironmentTest holds to the app's launch line, and
     * it holds this one out of it.
     */
    static final String MESSAGE_CUT = "JEMREC_MESSAGE_CUT";

    /** The class app_process runs: Main's name, written out because this
     *  file is compiled without Main off the phone. */
    static final String MAIN_CLASS = "com.jemcik.jemrec.shell.Main";

    /** The mode in [value]; OFF where there is none, or it is not a mode.
     *  See CallDecisions' modes for why OFF. */
    static int mode(@Nullable String value, LogLines log) {
        if (value != null) {
            try {
                int mode = Integer.parseInt(value.trim());
                if (CallDecisions.isMode(mode)) {
                    log.info("recording: mode " + mode + " from the environment");
                    return mode;
                }
            } catch (NumberFormatException ignored) {
                // Falls through: not a mode.
            }
        }
        log.warn("recording: no usable mode in the environment ('" + value
                + "'), capturing nothing until the app says otherwise");
        return CallDecisions.MODE_OFF;
    }

    /** "com.whatsapp,com.viber.voip": the messenger apps whose calls are
     *  recorded, as the environment and the command (Wire) give them.
     *  Package names only: letters, digits, dots and underscores. */
    static Set<String> apps(@Nullable String list) {
        Set<String> out = new LinkedHashSet<>();
        if (list != null) {
            for (String part : list.split(",")) {
                String app = part.trim();
                if (app.matches("[A-Za-z0-9_.]{1,200}")) {
                    out.add(app);
                }
            }
        }
        return out;
    }

    /** Exact call tracking: on only for "1". */
    static boolean tracking(@Nullable String value) {
        return "1".equals(value);
    }

    /** The settings as the environment carries them, each written so that
     *  its read - mode, apps and tracking here, AnswerSettings.parse,
     *  Quality.from, CallForm.from - gives it back. */
    static Map<String, String> environment(String token, int mode, Collection<String> apps, boolean tracking,
                                           AnswerSettings answer, int bitRate, CallForm form) {
        Map<String, String> env = new LinkedHashMap<>();
        env.put(TOKEN_ENV, token);
        env.put(MODE_ENV, String.valueOf(mode));
        env.put(VOIP_ENV, String.join(",", apps));
        env.put(TRACK_ENV, tracking ? "1" : "0");
        env.put(ANSWER_ENV, answer.wire());
        env.put(QUALITY_ENV, String.valueOf(bitRate));
        env.put(CALL_FORM_ENV, form.wire);
        return env;
    }

    /** A message handed over (MESSAGE_CUT): only for "1". */
    static boolean messageCut(@Nullable String value) {
        return "1".equals(value);
    }

    /** Hands a message cut by the framework's end to the fresh recorder,
     *  written so that messageCut reads it back - "0" too, every time: the
     *  fresh recorder's environment is this one's with [env] put over it
     *  (Child.run), so a "1" this recorder was started with, unwritten,
     *  passed on to every recorder after it, and one started at a later
     *  restart hung up the user's own call (the review of round 3's
     *  fixes). */
    static void handOver(Map<String, String> env, boolean messageCut) {
        env.put(MESSAGE_CUT, messageCut ? "1" : "0");
    }

    /**
     * The shell line that starts a recorder on [port], logging to [log]: the
     * app's launch line (DaemonLauncher) without its environment, which goes
     * on the process instead. As there: the log before kept as [log].1 - one
     * generation, the only record of what came before - and setsid, so the
     * recorder is in a session of its own and nothing that ends this one's
     * group takes it along. Each tool by its full path, as Shell.CMD is
     * (CodeQL alert 69); toybox has all three on Android 12 and later.
     */
    static String command(int port, String log) {
        return "/system/bin/mv -f " + log + " " + log + ".1 2>/dev/null; "
                + "/system/bin/setsid /system/bin/nohup /system/bin/app_process / " + MAIN_CLASS + " " + port
                + " < /dev/null > " + log + " 2>&1 &";
    }
}
