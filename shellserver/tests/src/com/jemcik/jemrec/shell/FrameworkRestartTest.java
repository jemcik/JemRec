package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.LongFunction;

import org.junit.Test;

/**
 * The recorder after Android's framework restarts (FrameworkRestart): the
 * recording closed, every service waited for at once within the cap, a
 * fresh recorder started, and this one ended - on a fake clock, with fake
 * services.
 */
public class FrameworkRestartTest {

    /** Each step, in order, at the fake clock: "end at <ms>", "start at
     *  <ms>", "exit <status>". */
    private final List<String> steps = new ArrayList<>();
    private final List<String> lines = new ArrayList<>();
    private long now;
    /** Whether a message handed to this recorder is unsettled (cutPending);
     *  ended at the recording's close when [cutSettlesAtClose], as the main
     *  looper may settle it while the steps wait. */
    private boolean cutNow;
    private boolean cutSettlesAtClose;
    /** What the fresh recorder was handed; null until one starts. */
    private Boolean handed;

    private final LogLines log = new LogLines() {
        @Override
        public void info(String line) {
            lines.add("I " + line);
        }

        @Override
        public void warn(String line) {
            lines.add("W " + line);
        }
    };

    /** Effects whose services missing at each moment are [missingAt]'s,
     *  the clock at 0 when the steps begin; the copy starts when
     *  [starts]. */
    private FrameworkRestart.Effects effects(LongFunction<Set<String>> missingAt, boolean starts) {
        return new FrameworkRestart.Effects() {
            @Override
            public void endRecording() {
                steps.add("end at " + now);
                if (cutSettlesAtClose) {
                    cutNow = false;
                }
            }

            @Override
            public boolean cutPending() {
                return cutNow;
            }

            @Override
            public boolean present(String service) {
                return !missingAt.apply(now).contains(service);
            }

            @Override
            public long nowMs() {
                return now;
            }

            @Override
            public void sleep(long ms) {
                now += ms;
            }

            @Override
            public boolean startSuccessor(boolean cut) {
                steps.add("start at " + now);
                handed = cut;
                return starts;
            }

            @Override
            public void exit(int status) {
                steps.add("exit " + status);
            }
        };
    }

    private static Set<String> all() {
        return new HashSet<>(FrameworkRestart.SERVICES);
    }

    @Test
    public void allBackAtOnceStartsTheCopyThenEnds() {
        FrameworkRestart.afterDeath(effects(t -> Set.of(), true), FrameworkRestart.SERVICES, FrameworkRestart.Noticed.DEATH_NOTICE, log);
        assertEquals(List.of("end at 0", "start at 0", "exit 0"), steps);
        assertEquals("I framework: a fresh recorder started; this one ends", lines.get(lines.size() - 1));
    }

    @Test
    public void theRecordingIsClosedBeforeTheWait() {
        FrameworkRestart.afterDeath(effects(t -> t < 20_000 ? all() : Set.of(), true), FrameworkRestart.SERVICES, FrameworkRestart.Noticed.DEATH_NOTICE, log);
        assertEquals(List.of("end at 0", "start at 20000", "exit 0"), steps);
        assertTrue(lines.contains("I framework: Android's services back after 20000 ms"));
    }

    @Test
    public void aMessageHandedOverIsReadAsTheEndIsNoticed() {
        // Unsettled as the framework ended: the main looper settles it while
        // the steps wait (its hang-up's asks give up, its cap gives the mute
        // back), and the fresh recorder still takes it over.
        cutNow = true;
        cutSettlesAtClose = true;
        FrameworkRestart.afterDeath(effects(t -> t < 20_000 ? all() : Set.of(), true), FrameworkRestart.SERVICES,
                FrameworkRestart.Noticed.DEATH_NOTICE, log);
        assertEquals(Boolean.TRUE, handed);
        cutNow = false;
        cutSettlesAtClose = false;
        handed = null;
        FrameworkRestart.afterDeath(effects(t -> Set.of(), true), FrameworkRestart.SERVICES,
                FrameworkRestart.Noticed.DEATH_NOTICE, log);
        assertEquals(Boolean.FALSE, handed);
    }

    @Test
    public void oneLateServiceIsWaitedFor() {
        FrameworkRestart.afterDeath(effects(t -> t < 45_000 ? Set.of("telecom") : Set.of(), true), FrameworkRestart.SERVICES, FrameworkRestart.Noticed.DEATH_NOTICE, log);
        assertEquals(List.of("end at 0", "start at 45000", "exit 0"), steps);
    }

    @Test
    public void everyServiceMustBeThereAtOnce() {
        // Each there by turns, never all together until 30 s: one that went
        // again (a second restart) counts.
        FrameworkRestart.afterDeath(effects(t -> t >= 30_000 ? Set.of()
                : (t / 1_000) % 2 == 0 ? Set.of("audio") : Set.of("phone"), true), FrameworkRestart.SERVICES,
                FrameworkRestart.Noticed.DEATH_NOTICE, log);
        assertEquals(List.of("end at 0", "start at 30000", "exit 0"), steps);
    }

    @Test
    public void notBackWithinTheCapEndsWithNoCopy() {
        FrameworkRestart.afterDeath(effects(t -> Set.of("phone", "telephony.registry"), true), FrameworkRestart.SERVICES, FrameworkRestart.Noticed.DEATH_NOTICE, log);
        assertEquals(List.of("end at 0", "exit 1"), steps);
        assertEquals(FrameworkRestart.WAIT_CAP_MS, now);
        assertTrue(lines.contains("W framework: telephony.registry, phone not back within 300 s"));
    }

    @Test
    public void backJustBeforeTheCapStartsTheCopy() {
        long last = FrameworkRestart.WAIT_CAP_MS - FrameworkRestart.POLL_MS;
        FrameworkRestart.afterDeath(effects(t -> t < last ? all() : Set.of(), true), FrameworkRestart.SERVICES, FrameworkRestart.Noticed.DEATH_NOTICE, log);
        assertEquals(List.of("end at 0", "start at " + last, "exit 0"), steps);
    }

    @Test
    public void aCopyThatWouldNotStartEndsThisOneAllTheSame() {
        FrameworkRestart.afterDeath(effects(t -> Set.of(), false), FrameworkRestart.SERVICES, FrameworkRestart.Noticed.DEATH_NOTICE, log);
        assertEquals(List.of("end at 0", "start at 0", "exit 1"), steps);
        assertEquals("W framework: no fresh recorder started; this one ends, for the app's revive to start one",
                lines.get(lines.size() - 1));
    }

    @Test
    public void anInterruptedWaitEndsWithNoCopy() {
        FrameworkRestart.Effects interrupted = new FrameworkRestart.Effects() {
            private final FrameworkRestart.Effects inner = effects(t -> all(), true);

            @Override
            public void endRecording() {
                inner.endRecording();
            }

            @Override
            public boolean cutPending() {
                return inner.cutPending();
            }

            @Override
            public boolean present(String service) {
                return inner.present(service);
            }

            @Override
            public long nowMs() {
                return inner.nowMs();
            }

            @Override
            public void sleep(long ms) throws InterruptedException {
                throw new InterruptedException();
            }

            @Override
            public boolean startSuccessor(boolean cut) {
                return inner.startSuccessor(cut);
            }

            @Override
            public void exit(int status) {
                inner.exit(status);
            }
        };
        try {
            FrameworkRestart.afterDeath(interrupted, FrameworkRestart.SERVICES, FrameworkRestart.Noticed.DEATH_NOTICE, log);
            assertEquals(List.of("end at 0", "exit 1"), steps);
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void aServiceNotThereAtStartIsNotWaitedFor() {
        // A build with no "phone" (nothing runs TeleService): the recorder
        // started without it, and its fresh copy is started at once.
        List<String> atStart = new ArrayList<>(FrameworkRestart.SERVICES);
        atStart.remove("phone");
        FrameworkRestart.afterDeath(effects(t -> Set.of("phone"), true), atStart, FrameworkRestart.Noticed.DEATH_NOTICE, log);
        assertEquals(List.of("end at 0", "start at 0", "exit 0"), steps);
    }

    /** A loop that throws [throwsFirst] times, then returns. */
    private static Runnable loop(int throwsFirst, int[] runs) {
        return () -> {
            runs[0]++;
            if (runs[0] <= throwsFirst) {
                throw new RuntimeException("android.os.DeadSystemException");
            }
        };
    }

    @Test
    public void theMainLoopRunsOnThroughAThrowWithTheFrameworkGone() {
        int[] runs = {0};
        FrameworkRestart.loopThrough(loop(2, runs), () -> true, log);
        assertEquals(3, runs[0]);
        assertEquals("W framework: the main thread threw with Android's framework ended, and runs on: "
                + "java.lang.RuntimeException: android.os.DeadSystemException", lines.get(0));
        assertEquals(2, lines.size());
    }

    @Test
    public void anyOtherThrowEndsTheMainLoopAsBefore() {
        int[] runs = {0};
        RuntimeException thrown = new IllegalStateException("not the framework's");
        try {
            FrameworkRestart.loopThrough(() -> {
                runs[0]++;
                throw thrown;
            }, () -> false, log);
            fail("the throw was taken");
        } catch (IllegalStateException e) {
            assertSame(thrown, e);
        }
        assertEquals(1, runs[0]);
        assertEquals(List.of(), lines);
    }

    @Test
    public void anErrorWithTheFrameworkGoneIsRunOnThroughToo() {
        int[] runs = {0};
        FrameworkRestart.loopThrough(() -> {
            if (++runs[0] == 1) {
                throw new AssertionError("from a handler");
            }
        }, () -> true, log);
        assertEquals(2, runs[0]);
    }

    @Test
    public void aLoopThatEndsByItselfEndsIt() {
        int[] runs = {0};
        FrameworkRestart.loopThrough(loop(0, runs), () -> {
            throw new AssertionError("asked with no throw");
        }, log);
        assertEquals(1, runs[0]);
    }

    @Test
    public void aThrowStartsTheStepsOnlyWhenThePingGoesUnanswered() {
        // Noticed already: gone, whatever a ping would say.
        assertTrue(FrameworkRestart.gone(true, null));
        assertTrue(FrameworkRestart.gone(true, true));
        // A throw before the death notice: the ping says it.
        assertTrue(FrameworkRestart.gone(false, false));
        assertFalse(FrameworkRestart.gone(false, true));
        // Nothing watched: only a notice says it, never a throw alone.
        assertFalse(FrameworkRestart.gone(false, null));
    }

    @Test
    public void theLogSaysWhichWayTheStepsBegan() {
        FrameworkRestart.afterDeath(effects(t -> Set.of(), true), FrameworkRestart.SERVICES,
                FrameworkRestart.Noticed.PING, log);
        assertTrue(String.join("\n", lines), lines.get(0).contains(
                "framework: Android's framework ended under the recorder (a throw, and the watched binder not answering a ping)"));
    }
}
