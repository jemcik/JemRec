package com.jemcik.jemrec.shell;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * One of Android's own tools run as a child of this process, for at most a
 * cap: how it ended, and what it printed on stdout and on stderr, apart.
 * Every tool the recorder runs goes through here - a read (Reads), a write
 * (Shield's settings), a wake (Wakes), a dump (Shell.dump, KillWatch) - so
 * none can hold a thread for good, and none is read the way it was not
 * meant to be.
 *
 * WHY ONE RUNNER (1.16.1's review round 1). Until then each place ran its
 * own, and they differed:
 * - Uncapped: the shield's settings writes and the heartbeat's `cmd appops
 *   set` waited on their child with no limit. A binder call that never
 *   returns - a framework that hangs - would hold the shield's thread
 *   until Android's watchdog ended the framework.
 * - Read after the end: a child that prints past a pipe's buffer (64 KiB on
 *   Linux) blocks until it is read. Read only once it ended, it was ended
 *   by the cap instead, and gave nothing. Here both pipes are read while
 *   the child runs, each on a thread of its own.
 * - Polled: Android's Process has no waitFor(long, TimeUnit) of its own, and
 *   the default polls exitValue() every 100 ms (java.lang.Process, libcore),
 *   so each wake at a call's start, and each run of the missed-call mark,
 *   took 100 ms at least. Here the end is waited for by waitFor(), which
 *   blocks, on a thread of its own, and the run waits for that thread at
 *   most the cap.
 *
 * ENDED: THE CHILD ALONE. On Android, Process.destroy() is kill(pid, SIGTERM)
 * on the child, with no process group (libcore ojluni UNIXProcess_md.c), and
 * destroyForcibly() is the same call: Android's UNIXProcess has no SIGKILL
 * of its own (android12-release). So a child's own children live on, and
 * hold its pipes; and tools are run directly, never through a script:
 * `settings` is a script that runs `cmd settings` without exec
 * (frameworks/base cmds/settings), and a capped kill of it left `cmd`
 * running, so `/system/bin/cmd settings` is run instead. A child that lives
 * on past its SIGTERM is not waited for (review round 2: a waitFor() after
 * the cap had no cap of its own).
 *
 * OUTPUT HELD OPEN past the child's end - a child of its own holding the
 * pipe - is no value, but seen only where this process was reading the
 * pipe when the child ended. Android's process reaper drains what is in a
 * pipe and closes it at the child's end, unless a read holds it then
 * (ProcessPipeInputStream.processExited, synchronized, in UNIXProcess,
 * android12-release; the host's JDK the same): a tool that ends before the
 * first read is read as the reaper left it, what was in the pipe at its end.
 *
 * Plain Java: tested with real processes off the phone (ChildTest).
 */
final class Child {

    private Child() {
    }

    /** How much of stderr is kept: a refusal's lines and the start of its
     *  stack trace, never a flood. */
    private static final int ERR_KEPT = 16 * 1024;

    /** How long its output is waited for once the child has exited: its
     *  pipes end with it, unless a child of its own holds them. */
    private static final long OUTPUT_END_MS = 1_000L;

    /** How a run went. */
    static final class Ran {
        /** The exit status; null where there is none to go by: it did not
         *  finish within the cap (and was ended), its output did not end
         *  with it, it could not be started, or the wait was interrupted -
         *  [failure] says which. */
        final @Nullable Integer exit;
        /** All it printed on stdout. */
        final String out;
        /** What it printed on stderr, the first ERR_KEPT bytes. */
        final String err;
        /** Why there is no exit; null where there is one. */
        final @Nullable String failure;

        Ran(@Nullable Integer exit, String out, String err, @Nullable String failure) {
            this.exit = exit;
            this.out = out;
            this.err = err;
            this.failure = failure;
        }

        /** stdout and stderr together, for a log line or a parser that read
         *  both before (Shell.runQuietly). */
        String both() {
            return err.isEmpty() ? out : out.isEmpty() ? err : out + (out.endsWith("\n") ? "" : "\n") + err;
        }
    }

    /**
     * Run [command] for at most [capMs]; ended then. Both pipes are read on
     * threads of their own, and the end waited for on the process itself:
     * a child the tool left behind holds the pipes past its end (a script's,
     * for one), and a read of them would wait for it - on the host's JDK a
     * read blocked on a pipe is not woken when the pipe is closed under it.
     */
    static Ran run(long capMs, String... command) {
        return run(capMs, Map.of(), command);
    }

    /** The same, with [env] added to the child's environment - this
     *  process's own otherwise, as ProcessBuilder gives it. In the
     *  environment, a secret stays out of the command line, which
     *  /proc/<pid>/cmdline shows for as long as the child runs (Launch). */
    static Ran run(long capMs, Map<String, String> env, String... command) {
        Process process;
        try {
            ProcessBuilder builder = new ProcessBuilder(command);
            builder.environment().putAll(env);
            process = builder.start();
        } catch (IOException | RuntimeException e) {
            return new Ran(null, "", "", "could not run: " + e);
        }
        CountDownLatch exited = new CountDownLatch(1);
        Thread waiter = new Thread(() -> {
            try {
                process.waitFor();
                exited.countDown();
            } catch (InterruptedException e) {
                // Nothing interrupts it; the thread ends.
                Thread.currentThread().interrupt();
            }
        }, "jemrec-child-wait");
        waiter.setDaemon(true);
        Drain out = new Drain(process.getInputStream(), Integer.MAX_VALUE, "jemrec-child-out");
        Drain err = new Drain(process.getErrorStream(), ERR_KEPT, "jemrec-child-err");
        try {
            process.getOutputStream().close();
            out.start();
            err.start();
            waiter.start();
            if (!exited.await(capMs, TimeUnit.MILLISECONDS)) {
                // Told to end, and not waited for past it: one that lives on
                // holds a daemon thread, never this caller.
                process.destroy();
                return new Ran(null, "", "", "did not finish within " + capMs + " ms");
            }
            int exit = process.exitValue();
            if (!out.ends(OUTPUT_END_MS) || !err.ends(OUTPUT_END_MS)) {
                // What it printed is not known whole: no value.
                return new Ran(null, "", "", "exit " + exit + ", its output held open past its end");
            }
            return new Ran(exit, out.text(), err.text(), null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Ran(null, "", "", "interrupted");
        } catch (IOException | RuntimeException e) {
            return new Ran(null, "", "", "could not run: " + e);
        } finally {
            process.destroy();
        }
    }

    /** One of the child's pipes, read to its end on a thread of its own,
     *  keeping the first [kept] bytes. */
    private static final class Drain extends Thread {
        private final InputStream in;
        private final int kept;
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        Drain(InputStream in, int kept, String name) {
            super(name);
            this.in = in;
            this.kept = kept;
            setDaemon(true);
        }

        @Override
        public void run() {
            try (InputStream stream = in) {
                byte[] buf = new byte[8 * 1024];
                int n;
                while ((n = stream.read(buf)) > 0) {
                    synchronized (bytes) {
                        int room = kept - bytes.size();
                        if (room > 0) {
                            bytes.write(buf, 0, Math.min(n, room));
                        }
                    }
                }
            } catch (IOException e) {
                // Closed under it as the child was ended: what it had is kept.
            }
        }

        /** Whether the pipe ended within [waitMs]. */
        boolean ends(long waitMs) throws InterruptedException {
            join(waitMs);
            return !isAlive();
        }

        String text() {
            synchronized (bytes) {
                return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
            }
        }
    }
}
