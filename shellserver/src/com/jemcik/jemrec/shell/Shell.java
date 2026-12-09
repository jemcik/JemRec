package com.jemcik.jemrec.shell;

import com.genymobile.scrcpy.util.Ln;

/**
 * The helpers every part of the recorder uses: a sleep that keeps the
 * interrupt, Android's own tools run as children (Child) and what they
 * printed, and closing without a fuss.
 */
final class Shell {

    private Shell() {
    }

    static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static Throwable rootCause(Throwable t) {
        return t.getCause() != null ? t.getCause() : t;
    }

    /** Where the plain classes' lines go here: the recorder's log. */
    static final LogLines LOG = new LogLines() {
        @Override
        public void info(String line) {
            Ln.i(line);
        }

        @Override
        public void warn(String line) {
            Ln.w(line);
        }
    };

    private static final Reads READS = new Reads(LOG);

    /** Android's `cmd`, by its full path, not looked up on PATH (CodeQL,
     *  code-scanning alert 69), as the app's getprop is (SystemProperty).
     *  Settings are read and written through it, not through the `settings`
     *  script, which runs `cmd settings` without exec: ended at its cap, the
     *  script went and `cmd` lived on (Child). */
    static final String CMD = "/system/bin/cmd";

    /** Android's `dumpsys`, by its full path too. */
    static final String DUMPSYS = "/system/bin/dumpsys";

    /** How long a write or a dump may take (Child): as long as a read. */
    static final long RUN_CAP_MS = Reads.CAP_MS;

    /**
     * A read of Android's state through one of its tools (`cmd settings
     * get`, `cmd appops get`): what it printed on stdout, one line
     * (Reads.joined); null - unknown - unless it exited 0 within
     * Reads.CAP_MS. Every read of a setting or an app op goes through here or
     * [readLines], so an error is never a value. dumpsys is read whole and
     * by its text ([dump], KillWatch): it exits 0 for a missing service too.
     */
    static @Nullable String read(String... command) {
        return READS.line(command);
    }

    /** [read], with its lines kept, for at most [capMs]: for MissedMark's
     *  `content query`. */
    static @Nullable String readLines(long capMs, String... command) {
        return READS.read(capMs, command);
    }

    /** Run a command for what it does (a write: `cmd appops set`)
     *  or for a dump read by its text (KillWatch's dumpsys), for at most
     *  RUN_CAP_MS, and return what it printed, stdout and stderr together,
     *  on one line (Reads.joined); null if it could not run or overran -
     *  ended then, and said. Its exit status is not looked at: for a
     *  setting's or an app op's value, use [read]. */
    static @Nullable String runQuietly(String... command) {
        String said = runCapped(RUN_CAP_MS, command);
        return said == null ? null : Reads.joined(said);
    }

    /** What [command] printed, stdout and stderr together, lines kept, for
     *  at most [capMs] (MissedMark's `content update`, [dump]); null if it
     *  could not run or overran - ended then, and said. */
    static @Nullable String runCapped(long capMs, String... command) {
        Child.Ran ran = Child.run(capMs, command);
        if (ran.exit == null) {
            Ln.w(String.join(" ", command) + ": " + ran.failure);
            return null;
        }
        return ran.both();
    }

    /** How long dumpsys waits on a service before it gives up on it
     *  (`dumpsys -T`; its own default is 10 s). Telecom's took 8 to 13 ms on
     *  the Android 14 AVD, a call up or not (2026-11-30). */
    static final int DUMP_TIMEOUT_MS = 2_000;

    /** The whole of `dumpsys <service>`, newlines kept, for the parsers;
     *  null if it could not be run - not an answer to read as "none". A
     *  service that does not answer within DUMP_TIMEOUT_MS ends it: dumpsys
     *  says so and stops. */
    static @Nullable String dump(String service) {
        String text = runCapped(RUN_CAP_MS, DUMPSYS, "-T", String.valueOf(DUMP_TIMEOUT_MS), service);
        if (text == null) {
            return null;
        }
        // Cut off at the cap, dumpsys says so ("*** SERVICE '...' DUMP
        // TIMEOUT (2000ms) EXPIRED ***", dumpsys.cpp) after what it had:
        // half a dump, read as whole, could answer "none" (review round 2
        // of 1.13.3).
        if (text.contains("DUMP TIMEOUT")) {
            Ln.w("dumpsys " + service + " did not finish within " + DUMP_TIMEOUT_MS + " ms");
            return null;
        }
        return text;
    }

    static void closeQuietly(AutoCloseable c) {
        if (c != null) {
            try {
                c.close();
            } catch (Exception ignored) {
                // Nothing useful to do, and the caller is already on its way out.
            }
        }
    }
}
