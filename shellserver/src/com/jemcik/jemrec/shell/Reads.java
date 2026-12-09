package com.jemcik.jemrec.shell;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;

/**
 * Android's state read through its own tools, run as children (Child) -
 * `cmd settings get`, `cmd appops get`, `content query`: what one printed on
 * stdout, and only where it exited 0. Anything else is unknown (null),
 * never a value.
 *
 * WHY. Until 1.16.1 the readers took stdout and stderr together and never
 * looked at the exit, so an error was read as the setting. With Android's
 * framework down - as while it restarts - `settings get global adb_enabled`
 * exits 20 and says "cmd: Can't find service: settings" on stderr, nothing
 * on stdout; `cmd appops get` the same for appops (the Android 12 and 17
 * emulators, 2026-12-07, the framework stopped under the recorder: the check
 * framework_restart_reads). AOSP says why: `settings` is a script running
 * `cmd settings`; cmd writes a missing service to stderr and returns 20,
 * and a binder call that fails to STDOUT with a negative status (cmd.cpp,
 * frameworks/native main, 2026-12-07). So the shield wrote USB debugging
 * back on at every look, and failed, and the pairing timeout's put-back
 * read the error as someone else's value and forgot what to put back.
 * scrcpy's command path read the same way for four years: stderr apart, and
 * a failure on any exit but 0 (Command.execReadLine, cc0902b13c).
 *
 * dumpsys is not read here: it exits 0 for a missing service too
 * (dumpsys.cpp), so only its text can tell (Shell.dump, and its parsers'
 * "no section" read as "cannot tell").
 *
 * What went wrong is logged once per read while it stays the same: the
 * shield reads every 10 s, and Android's framework can be down for a
 * minute - six of its looks in allow_this_wifi's restart on the Android 12
 * AVD (2026-12-06) - each a line otherwise. Each read that answers again after that
 * says so, with how many of its reads failed meanwhile. A read is known by
 * its command, long numbers masked: MissedMark's query carries a time.
 *
 * Plain Java: tested with real processes off the phone (ReadsTest).
 */
final class Reads {

    /** How long a read may take: a binder call that never returns - a
     *  framework that hangs - would hold the reading thread for good. */
    static final long CAP_MS = 10_000L;

    /** How much of what a tool said a log line takes. */
    static final int SAID_MAX = 300;

    private final LogLines log;

    /** Each read in trouble, by its key (keyOf): what went wrong last, and
     *  how many of its reads failed since its line. */
    private final Map<String, Trouble> troubles = new HashMap<>();

    /** The last thing a tool said on stderr with exit 0, logged once. */
    private @Nullable String lastSaid;

    private static final class Trouble {
        String failure;
        int failed;

        Trouble(String failure) {
            this.failure = failure;
            this.failed = 1;
        }
    }

    Reads(LogLines log) {
        this.log = log;
    }

    /**
     * What [command] printed on stdout, trimmed, its lines joined by " | "
     * ([joined], as Shell.runQuietly gives them, which the parsers read);
     * null unless it ran within CAP_MS and exited 0.
     */
    @Nullable String line(String... command) {
        String out = read(CAP_MS, command);
        return out == null ? null : joined(out);
    }

    /**
     * What [command] printed on stdout, whole, lines kept; null unless it ran
     * within [capMs] and exited 0 (Child).
     */
    @Nullable String read(long capMs, String... command) {
        String what = String.join(" ", command);
        Child.Ran ran = Child.run(capMs, command);
        String failure;
        if (ran.exit != null && ran.exit == 0) {
            if (!ran.err.isEmpty()) {
                // A refusal `content` prints with exit 0 goes to stderr (AOSP
                // cmds/content): a value all the same, which its reader
                // judges by its shape (MissedMark.answer). Logged once.
                saidOnStderr(what, said(ran.err));
            }
            noted(what, null);
            return ran.out;
        } else if (ran.exit != null) {
            // stderr for a missing service, stdout for a binder failure.
            failure = "exit " + ran.exit + (ran.out.isEmpty() && ran.err.isEmpty() ? ", nothing said"
                    : ": " + said(ran.err.isEmpty() ? ran.out : ran.err));
        } else {
            failure = ran.failure == null ? "no exit" : ran.failure;
        }
        noted(what, failure);
        return null;
    }

    /** A read's trouble, or none (null), against what its key last said. */
    private synchronized void noted(String what, @Nullable String failure) {
        String key = keyOf(what);
        Trouble trouble = troubles.get(key);
        if (failure == null) {
            if (trouble != null) {
                log.info("read: Android's tools answer again (" + what + "); " + trouble.failed
                        + " read(s) of it failed before");
                troubles.remove(key);
            }
            return;
        }
        if (trouble == null) {
            troubles.put(key, new Trouble(failure));
            log.warn("read: " + what + " - " + failure);
            return;
        }
        trouble.failed++;
        if (!failure.equals(trouble.failure)) {
            trouble.failure = failure;
            log.warn("read: " + what + " - " + failure);
        }
    }

    private synchronized void saidOnStderr(String what, String said) {
        if (!said.equals(lastSaid)) {
            lastSaid = said;
            log.warn("read: " + what + " - exit 0, said on stderr: " + said);
        }
    }

    /** Which read [what] is: its command, any run of ten digits or more -
     *  a time - masked. */
    static String keyOf(String what) {
        return what.replaceAll("\\d{10,}", "#");
    }

    /** All of [said] on one line, cut to SAID_MAX: a refusal's reason is on
     *  its second line (`content`: "Error while accessing provider", then
     *  the exception). */
    static String said(String said) {
        String line = said.trim().replaceAll("\\s*\\R\\s*", " | ");
        return line.length() <= SAID_MAX ? line : line.substring(0, SAID_MAX) + "...";
    }

    /** [out]'s lines, ended as BufferedReader.readLine ends them (\n, \r
     *  or \r\n), joined by " | ", empty lines at the start dropped, and
     *  trimmed: one line for a parser or a log. Shell.slurp's form, which
     *  every tool's output took until 1.16.1. */
    static String joined(String out) {
        StringBuilder line = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new StringReader(out))) {
            String next;
            while ((next = reader.readLine()) != null) {
                if (line.length() > 0) {
                    line.append(" | ");
                }
                line.append(next);
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return line.toString().trim();
    }
}
