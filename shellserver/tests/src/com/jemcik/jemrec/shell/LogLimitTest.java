package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * The recorder's lines that a process can cause in a loop (LogLimit): one in
 * ten seconds, with the count of all of them, and each kind on its own.
 */
public class LogLimitTest {

    @Test
    public void oneLineInTheGapSaysHowManyCame() {
        LogLimit limit = new LogLimit(10_000);
        // The clock starts at the boot: the first is said there too.
        assertEquals(1, limit.count(0));
        assertEquals(0, limit.count(5_000));
        assertEquals(0, limit.count(9_999));
        assertEquals("said again with the ones held back", 4, limit.count(10_000));
        assertEquals(0, limit.count(19_999));
        assertEquals(6, limit.count(20_000));
        assertEquals("a long quiet: said at once", 7, limit.count(3_600_000));
    }

    @Test
    public void eachKindHasItsOwnGap() {
        // A refusal does not hide a dropped connection's line (review R36).
        LogLimit refusals = new LogLimit(10_000);
        LogLimit drops = new LogLimit(10_000);
        assertEquals(1, refusals.count(100_000));
        assertEquals(1, drops.count(100_001));
        assertEquals(0, refusals.count(100_002));
    }
}
