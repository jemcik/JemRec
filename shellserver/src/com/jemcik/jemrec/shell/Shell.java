package com.jemcik.jemrec.shell;

import com.genymobile.scrcpy.util.Ln;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * The helpers every part of the recorder uses: a sleep that keeps the
 * interrupt, Android's own tools run as children and what they printed, and
 * closing without a fuss.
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

    /** Run a command, return what it printed, or null if it could not run. */
    static @Nullable String runQuietly(String... command) {
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            String said = slurp(process);
            process.waitFor();
            return said;
        } catch (Throwable t) {
            Ln.w("could not run " + String.join(" ", command) + ": " + t);
            return null;
        }
    }

    /**
     * Run a command for at most [capMs], and return what it printed, lines
     * kept; null if it could not run or overran - ended then. For a tool
     * that prints little (MissedMark's `content`): what it prints is read
     * once it is over, and a print past the pipe's buffer would hold it
     * there until the cap.
     */
    static @Nullable String runCapped(long capMs, String... command) {
        Process process = null;
        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).start();
            if (!process.waitFor(capMs, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                Ln.w(command[0] + " " + command[1] + " did not finish within " + capMs + " ms");
                return null;
            }
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8 * 1024];
            int n;
            try (java.io.InputStream in = process.getInputStream()) {
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Throwable t) {
            Ln.w("could not run " + String.join(" ", command) + ": " + t);
            return null;
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }

    /** Everything a finished child printed, one line, trimmed. */
    static String slurp(Process process) throws IOException {
        StringBuilder out = new StringBuilder();
        try (BufferedReader reader =
                     new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (out.length() > 0) {
                    out.append(" | ");
                }
                out.append(line);
            }
        }
        return out.toString().trim();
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
        try {
            Process process = new ProcessBuilder("dumpsys", "-T", String.valueOf(DUMP_TIMEOUT_MS), service)
                    .redirectErrorStream(true).start();
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[64 * 1024];
            int n;
            try (java.io.InputStream in = process.getInputStream()) {
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
            }
            process.waitFor();
            String text = new String(out.toByteArray(), StandardCharsets.UTF_8);
            // Cut off at the cap, dumpsys says so ("*** SERVICE '...' DUMP
            // TIMEOUT (2000ms) EXPIRED ***", dumpsys.cpp) after what it had:
            // half a dump, read as whole, could answer "none" (review round 2
            // of 1.13.3).
            if (text.contains("DUMP TIMEOUT")) {
                Ln.w("dumpsys " + service + " did not finish within " + DUMP_TIMEOUT_MS + " ms");
                return null;
            }
            return text;
        } catch (Throwable t) {
            Ln.w("could not run dumpsys " + service + ": " + t);
            return null;
        }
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
