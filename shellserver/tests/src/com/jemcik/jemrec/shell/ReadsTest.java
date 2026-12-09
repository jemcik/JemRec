package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Reads: a tool's stdout is a value only where it exited 0. Each case is a
 * real child process, saying what Android's tools said on the Android 12 and
 * 17 emulators with the framework stopped (2026-12-07, the check
 * framework_restart_reads) and what AOSP's cmd.cpp says of a binder failure.
 */
public class ReadsTest {

    private static final class Lines implements LogLines {
        final List<String> said = new ArrayList<>();

        @Override
        public void info(String line) {
            said.add("I " + line);
        }

        @Override
        public void warn(String line) {
            said.add("W " + line);
        }
    }

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final Lines log = new Lines();
    private final Reads reads = new Reads(log);

    /** /bin/sh running [script]. */
    private static String[] sh(String script) {
        return new String[] {"/bin/sh", "-c", script};
    }

    @Test
    public void exitZeroIsTheValue() {
        assertEquals("1", reads.line(sh("echo 1")));
        // A setting never set: "null", a value (SettingsService).
        assertEquals("null", reads.line(sh("echo null")));
        assertEquals(List.of(), log.said);
    }

    @Test
    public void aMissingServiceIsUnknownNotItsError() {
        // `settings get global adb_enabled` with the framework down.
        assertNull(reads.line(sh("echo \"cmd: Can't find service: settings\" >&2; exit 20")));
        assertEquals(1, log.said.size());
        assertTrue(log.said.get(0), log.said.get(0).startsWith("W read: /bin/sh -c "));
        assertTrue(log.said.get(0), log.said.get(0).endsWith(" - exit 20: cmd: Can't find service: settings"));
    }

    @Test
    public void aBinderFailureOnStdoutIsUnknown() {
        // cmd.cpp: "cmd: Failure calling service ..." to STDOUT and a negative
        // status, which a process exit carries as 256 less it.
        assertNull(reads.line(sh("echo 'cmd: Failure calling service settings: Failed transaction (-32)'; exit 224")));
        assertTrue(log.said.get(0), log.said.get(0).endsWith(
                " - exit 224: cmd: Failure calling service settings: Failed transaction (-32)"));
    }

    @Test
    public void badArgumentsAreUnknown() {
        // SettingsService: bad arguments to stderr, result -1.
        assertNull(reads.line(sh("echo 'Invalid namespace' >&2; exit 255")));
        assertNull(reads.line(sh("exit 1")));
        assertTrue(log.said.get(1), log.said.get(1).endsWith(" - exit 1, nothing said"));
    }

    @Test
    public void stderrIsNeverPartOfTheValue() {
        // With exit 0, said on stderr too: a refusal `content` prints so
        // (AOSP cmds/content). The value is stdout's; what stderr said is
        // logged.
        assertEquals("", reads.line(sh("echo 'Error while accessing provider:call_log' >&2")));
        assertEquals("1", reads.line(sh("echo 1; echo noise >&2")));
        assertTrue(log.said.get(0), log.said.get(0).endsWith(
                " - exit 0, said on stderr: Error while accessing provider:call_log"));
    }

    @Test
    public void lineJoinsLinesAsSlurpDidAndReadKeepsThem() {
        assertEquals("a | b", reads.line(sh("printf 'a\\nb\\n'")));
        assertEquals("a\nb\n", reads.read(Reads.CAP_MS, sh("printf 'a\\nb\\n'")));
    }

    @Test
    public void aReadPastItsCapIsUnknown() {
        long started = System.nanoTime();
        assertNull(reads.read(300, sh("sleep 5; echo 1")));
        assertTrue(System.nanoTime() - started < 3_000_000_000L);
        assertTrue(log.said.get(0), log.said.get(0).endsWith(" - did not finish within 300 ms"));
    }

    @Test
    public void aToolThatCannotRunIsUnknown() {
        assertNull(reads.line("/nonexistent/settings", "get", "global", "adb_enabled"));
        assertTrue(log.said.get(0), log.said.get(0).startsWith(
                "W read: /nonexistent/settings get global adb_enabled - could not run: "));
    }

    @Test
    public void eachReadsTroubleIsLoggedOnceUntilItAnswersAgain() throws IOException {
        // The shield's look every 10 s while Android restarts: one line a
        // read, not one a look. A read that answers says so, with how many
        // of its own failed; a read still failing says nothing more.
        File up = new File(folder.getRoot(), "up");
        String settings = "test -f " + up + " && echo 0 || { echo \"cmd: Can't find service: settings\" >&2; exit 20; }";
        String appops = "test -f " + up + " && echo allow || { echo \"cmd: Can't find service: appops\" >&2; exit 20; }";
        for (int i = 0; i < 6; i++) {
            assertNull(reads.line(sh(settings)));
        }
        assertEquals(1, log.said.size());
        // Another read: a line of its own, naming it (the listener's, the
        // overlay's), however alike its failure.
        assertNull(reads.line(sh(appops)));
        assertEquals(2, log.said.size());
        assertTrue(log.said.get(1), log.said.get(1).contains("Can't find service: appops"));
        assertTrue(up.createNewFile());
        assertEquals("0", reads.line(sh(settings)));
        assertEquals(3, log.said.size());
        assertTrue(log.said.get(2), log.said.get(2).startsWith("I read: Android's tools answer again ("));
        assertTrue(log.said.get(2), log.said.get(2).endsWith("; 6 read(s) of it failed before"));
        assertEquals("0", reads.line(sh(settings)));
        assertEquals(3, log.said.size());
        assertTrue(up.delete());
        // Trouble after an answer is said again; the other read, still in its
        // own, says nothing more.
        assertNull(reads.line(sh(settings)));
        assertNull(reads.line(sh(appops)));
        assertEquals(4, log.said.size());
        assertTrue(log.said.get(3), log.said.get(3).startsWith("W read: "));
    }

    @Test
    public void aChangedTroubleIsSaidAndAnExitZeroIsNotCounted() throws IOException {
        File state = new File(folder.getRoot(), "state");
        String read = "s=$(cat " + state + " 2>/dev/null); case \"$s\" in "
                + "gone) echo \"cmd: Can't find service: settings\" >&2; exit 20;; "
                + "busy) echo 'cmd: Failure calling service settings' ; exit 224;; "
                + "noisy) echo 1; echo noise >&2;; "
                + "*) echo 1;; esac";
        Files.write(state.toPath(), "gone".getBytes(StandardCharsets.UTF_8));
        assertNull(reads.line(sh(read)));
        Files.write(state.toPath(), "busy".getBytes(StandardCharsets.UTF_8));
        assertNull(reads.line(sh(read)));
        assertEquals(2, log.said.size());
        assertTrue(log.said.get(1), log.said.get(1).endsWith("exit 224: cmd: Failure calling service settings"));
        // Exit 0 with something on stderr is a value: it ends the trouble,
        // and is no failed read of its own.
        Files.write(state.toPath(), "noisy".getBytes(StandardCharsets.UTF_8));
        assertEquals("1", reads.line(sh(read)));
        assertTrue(log.said.toString(), log.said.get(2).endsWith(" - exit 0, said on stderr: noise"));
        assertTrue(log.said.toString(), log.said.get(3).endsWith("; 2 read(s) of it failed before"));
        Files.write(state.toPath(), "ok".getBytes(StandardCharsets.UTF_8));
        assertEquals("1", reads.line(sh(read)));
        assertEquals(4, log.said.size());
    }

    @Test
    public void aReadIsKnownByItsCommandItsTimeMasked() {
        // MissedMark's query carries the ring's time: its looks are one read.
        assertEquals(Reads.keyOf("content query --where date>=1796562221247 AND date<=1796562228747"),
                Reads.keyOf("content query --where date>=1796562231247 AND date<=1796562238747"));
        assertTrue(!Reads.keyOf("cmd settings get global adb_enabled")
                .equals(Reads.keyOf("cmd settings get global adb_wifi_enabled")));
    }

    @Test
    public void whatAToolSaidIsShownWholeOnOneLine() {
        // `content`'s refusal: the reason is the second line.
        assertEquals("Error while accessing provider:call_log | java.lang.SecurityException: Permission Denial",
                Reads.said("Error while accessing provider:call_log\njava.lang.SecurityException: Permission Denial\n"));
        String longer = "x".repeat(Reads.SAID_MAX + 5);
        assertEquals("x".repeat(Reads.SAID_MAX) + "...", Reads.said(longer));
    }

    @Test
    public void linesJoinAsSlurpJoinedThem() {
        // BufferedReader.readLine's ends, empty lines at the start dropped.
        assertEquals("a | b", Reads.joined("a\nb\n"));
        assertEquals("a", Reads.joined("\na\n"));
        assertEquals("a | b", Reads.joined("a\rb"));
        assertEquals("a |  | b", Reads.joined("a\r\n\r\nb"));
        assertEquals("", Reads.joined(""));
    }
}
