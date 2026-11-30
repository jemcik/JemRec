package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertEquals;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import org.junit.Test;

/**
 * The call watch's executor (Arrivals): Telecom looked at as a state
 * arrives, on the thread it arrives on, and that look handed to the state
 * when it is handled - later, on the watch's own thread. A look taken when
 * the state is handled instead is what took an answered call for an app's on
 * the Android 13 AVD (2026-11-30).
 */
public class ArrivalsTest {

    /** The main looper: runnables waiting until the test lets them run. */
    private final Queue<Runnable> main = new ArrayDeque<>();
    private int telecom = CallStates.TELECOM_PHONE;
    private final Arrivals arrivals = new Arrivals(() -> telecom, main::add);

    @Test
    public void theLookIsTakenAsTheStateArrives() {
        List<Integer> seen = new ArrayList<>();
        arrivals.execute(() -> seen.add(arrivals.current()));
        // The call ends while the state waits on the main thread.
        telecom = CallStates.TELECOM_NONE;
        assertEquals(1, main.size());
        main.remove().run();
        assertEquals(List.of(CallStates.TELECOM_PHONE), seen);
    }

    @Test
    public void eachStateHasItsOwnLook() {
        List<Integer> seen = new ArrayList<>();
        arrivals.execute(() -> seen.add(arrivals.current()));
        telecom = CallStates.TELECOM_APP;
        arrivals.execute(() -> seen.add(arrivals.current()));
        while (!main.isEmpty()) {
            main.remove().run();
        }
        assertEquals(List.of(CallStates.TELECOM_PHONE, CallStates.TELECOM_APP), seen);
    }

    @Test
    public void outsideAStateThereIsNoLook() {
        assertEquals(CallStates.TELECOM_UNKNOWN, arrivals.current());
        arrivals.execute(() -> {
            throw new IllegalStateException("a state that fails");
        });
        try {
            main.remove().run();
        } catch (IllegalStateException expected) {
            // The state's own failure: the look still goes with it.
        }
        assertEquals(CallStates.TELECOM_UNKNOWN, arrivals.current());
    }
}
