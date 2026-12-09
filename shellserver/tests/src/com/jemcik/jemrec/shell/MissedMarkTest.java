package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/**
 * A call the machine took and the user never did, marked missed in the
 * phone's call log (MissedMark): the rows read as `content` prints them, the
 * one row that is the call's, and the update, which touches nothing else.
 */
public class MissedMarkTest {

    // Beside the answered call of the Android 17 AVD's probe, 2026-12-06
    // (its row dated 1796562227747): rung in by the emulator, answered 2 s
    // in, 8 s active. The ring as the recorder hears it is made up here -
    // the probe ran no recorder; the emulator checks measure the real
    // offset (answering, greeting_hangup).
    private static final long RANG = 1_796_562_227_900L;
    private static final long ANSWERED = RANG + 2_000L;
    private static final long ENDED = ANSWERED + 8_400L;

    /** Written as Telecom writes a call's row: once it is over. */
    private static MissedMark.Row row(long id, long date, int type, long seconds) {
        return new MissedMark.Row(id, date, type, seconds, ENDED + 300);
    }

    private static MissedMark.Row written(long id, long date, int type, long seconds, long written) {
        return new MissedMark.Row(id, date, type, seconds, written);
    }

    @Test
    public void rowsAreReadAsContentPrintsThem() {
        // As `content query` prints them (the Android 17 AVD, 2026-12-06),
        // and a provider that keeps no last_modified: NULL.
        String printed = "Row: 0 _id=4691, date=1796562227747, type=1, duration=8, last_modified=1796562238412\n"
                + "Row: 1 _id=4692, date=1796562241958, type=3, duration=0, last_modified=NULL\n";
        List<MissedMark.Row> rows = MissedMark.parse(printed);
        assertEquals(2, rows.size());
        assertEquals(4691L, rows.get(0).id);
        assertEquals(1_796_562_227_747L, rows.get(0).date);
        assertEquals(1, rows.get(0).type);
        assertEquals(8L, rows.get(0).seconds);
        assertEquals(1_796_562_238_412L, rows.get(0).written);
        assertEquals(3, rows.get(1).type);
        assertEquals(0L, rows.get(1).written);
    }

    @Test
    public void noRowsIsNone() {
        assertTrue(MissedMark.parse("No result found.").isEmpty());
        assertTrue(MissedMark.parse(null).isEmpty());
        assertTrue(MissedMark.parse("").isEmpty());
        // Not a row of the log's: an error the tool printed.
        assertTrue(MissedMark.parse("Error while accessing provider:call_log").isEmpty());
    }

    @Test
    public void theCallsOwnRowIsPicked() {
        // Dated a little before the ring the recorder heard: Telecom makes
        // the call before telephony says it rings.
        MissedMark.Row own = row(4691, RANG - 153, 1, 8);
        assertSame(own, MissedMark.pick(Arrays.asList(own), RANG, ANSWERED, ENDED, RANG));
    }

    @Test
    public void onlyAnIncomingRowIsPicked() {
        // Already missed, an outgoing call, a declined one: never changed.
        for (int type : new int[]{2, 3, 5, 6, 7}) {
            assertNull("type " + type,
                    MissedMark.pick(Arrays.asList(row(1, RANG, type, 8)), RANG, ANSWERED, ENDED, RANG));
        }
    }

    @Test
    public void aRowDatedAwayFromTheRingIsNotTheCalls() {
        // The user's own call just before - rung, answered and over before
        // this one rang - is dated earlier than the window.
        MissedMark.Row before = row(1, RANG - MissedMark.BEFORE_RING_MS - 1, 1, 1);
        MissedMark.Row after = row(2, RANG + MissedMark.AFTER_RING_MS + 1, 1, 1);
        assertNull(MissedMark.pick(Arrays.asList(before, after), RANG, ANSWERED, ENDED, RANG));
        // The window's own edges are in it.
        MissedMark.Row first = row(3, RANG - MissedMark.BEFORE_RING_MS, 1, 1);
        assertSame(first, MissedMark.pick(Arrays.asList(first), RANG, ANSWERED, ENDED, RANG));
        MissedMark.Row last = row(4, RANG + MissedMark.AFTER_RING_MS, 1, 1);
        assertSame(last, MissedMark.pick(Arrays.asList(last), RANG, ANSWERED, ENDED, RANG));
    }

    @Test
    public void aCallsFiltersCanDateItSecondsBeforeItRings() {
        // A screening app given its 5 s: Telecom made the call, and dated
        // it, that long before telephony said it rang.
        MissedMark.Row own = row(4691, RANG - 5_300, 1, 8);
        assertSame(own, MissedMark.pick(Arrays.asList(own), RANG, ANSWERED, ENDED, RANG));
    }

    @Test
    public void anEarlierCallsRowIsNeverTheCallsWhateverItsDate() {
        // The first look can come before Telecom writes this call's row: an
        // earlier call's, written before this one rang, is all there is.
        MissedMark.Row earlier = written(4690, RANG - 3_000, 1, 1, RANG - 1_000);
        assertNull(MissedMark.pick(Arrays.asList(earlier), RANG, ANSWERED, ENDED, RANG));
        // And once the call's own is there, it is the one, though dated
        // further from the ring.
        MissedMark.Row own = row(4691, RANG - 4_000, 1, 8);
        assertSame(own, MissedMark.pick(Arrays.asList(earlier, own), RANG, ANSWERED, ENDED, RANG));
    }

    @Test
    public void aClockSetBackMidCallStillFindsTheCallsRow() {
        // Rang at RANG by the clock then; set back 60 s during a 25 s call,
        // Telecom's write at the end reads 35 s before the ring (1.16's
        // review round 2).
        long ringToEnd = 25_000;
        long wallAtEnd = RANG + ringToEnd - 60_000;
        long from = MissedMark.writtenFrom(RANG, wallAtEnd, ringToEnd);
        assertEquals(RANG - 60_000, from);
        MissedMark.Row own = written(4691, RANG - 200, 1, 8, wallAtEnd - 100);
        assertNull(MissedMark.pick(Arrays.asList(own), RANG, ANSWERED, ENDED, RANG));
        assertSame(own, MissedMark.pick(Arrays.asList(own), RANG, ANSWERED, ENDED, from));
        // Set forward, or not at all: the ring.
        assertEquals(RANG, MissedMark.writtenFrom(RANG, RANG + ringToEnd + 60_000, ringToEnd));
        assertEquals(RANG, MissedMark.writtenFrom(RANG, RANG + ringToEnd, ringToEnd));
        assertEquals(RANG, MissedMark.writtenFrom(RANG, 0, ringToEnd));
    }

    @Test
    public void aProviderThatKeepsNoTimeIsReadByTheWindowAlone() {
        MissedMark.Row own = written(4691, RANG - 200, 1, 8, 0);
        assertSame(own, MissedMark.pick(Arrays.asList(own), RANG, ANSWERED, ENDED, RANG));
    }

    @Test
    public void aRowLongerThanTheMachineHadTheCallIsNotTheCalls() {
        long had = ENDED - ANSWERED;
        long most = (had + MissedMark.DURATION_SLACK_MS) / 1000;
        assertSame(null, MissedMark.pick(Arrays.asList(row(1, RANG, 1, most + 1)), RANG, ANSWERED, ENDED, RANG));
        MissedMark.Row fits = row(2, RANG, 1, most);
        assertSame(fits, MissedMark.pick(Arrays.asList(fits), RANG, ANSWERED, ENDED, RANG));
    }

    @Test
    public void ofTwoInTheWindowTheNearestTheRingIsPicked() {
        MissedMark.Row near = row(2, RANG - 100, 1, 8);
        MissedMark.Row far = row(1, RANG - 2_000, 1, 1);
        assertSame(near, MissedMark.pick(Arrays.asList(far, near), RANG, ANSWERED, ENDED, RANG));
        assertSame(near, MissedMark.pick(Arrays.asList(near, far), RANG, ANSWERED, ENDED, RANG));
    }

    @Test
    public void theUpdateNamesTheRowAndOnlyWhileItIsIncoming() {
        MissedMark.Row own = row(4691, 1_796_562_227_747L, 1, 8);
        assertArrayEquals(new String[]{"/system/bin/content", "update", "--uri", "content://call_log/calls",
                "--bind", "type:i:3", "--where", "_id=4691 AND type=1 AND date=1796562227747"},
                MissedMark.update(own));
        assertArrayEquals(new String[]{"/system/bin/content", "query", "--uri", "content://call_log/calls",
                "--projection", "_id:date:type:duration:last_modified",
                "--where", "date>=" + (RANG - MissedMark.BEFORE_RING_MS) + " AND date<=" + (RANG + MissedMark.AFTER_RING_MS),
                "--sort", "date"}, MissedMark.query(RANG));
    }

    /** The phone's call log as `content` sees it, and the time. */
    private static class Log implements MissedMark.Effects {
        final List<MissedMark.Row> rows = new ArrayList<>();
        final List<String> said = new ArrayList<>();
        final List<String> reported = new ArrayList<>();
        final List<String> updates = new ArrayList<>();
        long now;
        /** The row Telecom writes once [writeAt] has come. */
        MissedMark.Row pending;
        long writeAt;
        /** Whether the provider takes the update. */
        boolean takes = true;
        /** What the update prints. */
        String updatePrints = "";
        /** Queries after the update that do not run (null), before one does. */
        int readBackFails;
        /** Queries after the update that print a refusal, before one does
         *  not. */
        int readBackRefused;

        /** A query, as Reads gives it: stdout alone, or null where `content`
         *  could not be read. A refusal goes to stderr with exit 0 (AOSP
         *  cmds/content), so stdout then has nothing. The same log as
         *  [run]'s, which gives both. */
        @Override
        public String read(String[] command) {
            String printed = run(command);
            return printed != null && printed.startsWith("Error while accessing provider") ? "" : printed;
        }

        @Override
        public String run(String[] command) {
            if (pending != null && now >= writeAt) {
                rows.add(pending);
                pending = null;
            }
            if (command[1].equals("update")) {
                updates.add(command[7]);
                if (takes) {
                    for (int i = 0; i < rows.size(); i++) {
                        MissedMark.Row r = rows.get(i);
                        if (command[7].equals("_id=" + r.id + " AND type=1 AND date=" + r.date)) {
                            rows.set(i, new MissedMark.Row(r.id, r.date, 3, r.seconds, r.written));
                        }
                    }
                }
                return updatePrints;
            }
            if (!updates.isEmpty() && readBackFails > 0) {
                readBackFails--;
                return null;
            }
            if (!updates.isEmpty() && readBackRefused > 0) {
                readBackRefused--;
                return "Error while accessing provider:call_log\n";
            }
            if (rows.isEmpty()) {
                return "No result found.\n";
            }
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < rows.size(); i++) {
                MissedMark.Row r = rows.get(i);
                out.append("Row: ").append(i).append(" _id=").append(r.id).append(", date=").append(r.date)
                        .append(", type=").append(r.type).append(", duration=").append(r.seconds)
                        .append(", last_modified=").append(r.written == 0 ? "NULL" : String.valueOf(r.written))
                        .append('\n');
            }
            return out.toString();
        }

        @Override
        public void sleep(long ms) {
            now += ms;
        }

        @Override
        public long now() {
            return now;
        }

        @Override
        public void info(String line) {
            said.add("I " + line);
        }

        @Override
        public void warn(String line) {
            said.add("W " + line);
        }

        @Override
        public void report(String line) {
            reported.add(line);
        }
    }

    @Test
    public void theRowWrittenLateIsWaitedForThenMarked() {
        Log log = new Log();
        log.pending = row(4691, RANG - 153, 1, 8);
        log.writeAt = 3_000L;
        assertEquals(MissedMark.Result.MARKED, MissedMark.mark(log, RANG, ANSWERED, ENDED, RANG));
        assertEquals(3, log.rows.get(0).type);
        assertEquals(1, log.updates.size());
        assertTrue(log.said.get(0), log.said.get(0).startsWith("I missed: row 4691 "));
        assertEquals(Arrays.asList(MissedMark.REPORT_MARKED), log.reported);
    }

    @Test
    public void anotherRowIsNeverTouched() {
        // The user's own answered call before it, and a missed one after.
        Log log = new Log();
        MissedMark.Row users = written(4689, RANG - 60_000, 1, 40, RANG - 15_000);
        MissedMark.Row own = row(4691, RANG - 153, 1, 8);
        MissedMark.Row later = row(4692, RANG + 14_000, 3, 0);
        log.rows.addAll(Arrays.asList(users, own, later));
        assertEquals(MissedMark.Result.MARKED, MissedMark.mark(log, RANG, ANSWERED, ENDED, RANG));
        assertEquals(Arrays.asList("_id=4691 AND type=1 AND date=" + own.date), log.updates);
        assertEquals(1, log.rows.get(0).type);
        assertEquals(3, log.rows.get(1).type);
    }

    @Test
    public void noRowWithinTheWaitIsSaidAndLeft() {
        Log log = new Log();
        log.rows.add(row(4689, RANG - 60_000, 1, 40));
        assertEquals(MissedMark.Result.NO_ROW, MissedMark.mark(log, RANG, ANSWERED, ENDED, RANG));
        assertTrue(log.updates.isEmpty());
        assertTrue(log.now >= MissedMark.WAIT_MS);
        assertTrue(log.now < MissedMark.WAIT_MS + MissedMark.LOOK_EVERY_MS);
        assertTrue(log.said.get(0), log.said.get(0).startsWith("W missed: no call log row"));
        assertEquals(Arrays.asList(
                "the phone's call log: no entry for this call within 15 s, so it was not marked missed"), log.reported);
    }

    @Test
    public void anUpdateTheProviderRefusesIsSaid() {
        // A vendor's provider that will not take it: the row stays answered.
        Log log = new Log();
        log.takes = false;
        log.rows.add(row(4691, RANG - 153, 1, 8));
        assertEquals(MissedMark.Result.NOT_MARKED, MissedMark.mark(log, RANG, ANSWERED, ENDED, RANG));
        assertEquals(1, log.rows.get(0).type);
        assertTrue(log.said.get(0), log.said.get(0).startsWith("W missed: row 4691 "));
        // Said in Copy a report: off the phone, nothing else shows it.
        assertEquals(Arrays.asList(MissedMark.REPORT_NOT_MARKED), log.reported);
    }

    @Test
    public void aLogThatCannotBeReadIsWaitedOutAndSaidSoNotNoRow() {
        // Android restarting at the call's end, or a tool that will not run:
        // every query unread - by Reads (null), or by `content` itself, which
        // fails with exit 0 and nothing on stdout (""). Until 1.16.1 the
        // report said there was no entry for the call.
        for (String unread : new String[] {null, ""}) {
            Log log = new Log() {
                @Override
                public String read(String[] command) {
                    return unread;
                }
            };
            log.rows.add(row(4691, RANG - 153, 1, 8));
            assertEquals(MissedMark.Result.NOT_READ, MissedMark.mark(log, RANG, ANSWERED, ENDED, RANG));
            assertTrue(log.updates.isEmpty());
            assertTrue(log.now >= MissedMark.WAIT_MS);
            assertTrue(log.said.get(0), log.said.get(0).startsWith("W missed: the call log could not be read"));
            assertEquals(Arrays.asList(
                    "the phone's call log: could not be read when the 15 s were up, so it was not marked missed"),
                    log.reported);
        }
    }

    @Test
    public void aLogUnreadAtFirstIsReadOnceItAnswers() {
        Log log = new Log() {
            int unread = 3;

            @Override
            public String read(String[] command) {
                return unread-- > 0 ? null : run(command);
            }
        };
        log.rows.add(row(4691, RANG - 153, 1, 8));
        assertEquals(MissedMark.Result.MARKED, MissedMark.mark(log, RANG, ANSWERED, ENDED, RANG));
        assertEquals(Arrays.asList(MissedMark.REPORT_MARKED), log.reported);
    }

    @Test
    public void aCallUnderASecondIsLeftAnswered() {
        // 0 s, as Telecom writes every missed call: marked, the app could
        // not tell it from one (1.16's review). Left as it is.
        Log log = new Log();
        log.rows.add(row(4691, RANG - 153, 1, 0));
        assertEquals(MissedMark.Result.TOO_SHORT, MissedMark.mark(log, RANG, ANSWERED, ENDED, RANG));
        assertTrue(log.updates.isEmpty());
        assertEquals(1, log.rows.get(0).type);
        assertEquals(Arrays.asList(MissedMark.REPORT_TOO_SHORT), log.reported);
    }

    @Test
    public void aReadBackThatDidNotRunIsTriedOnceMore() {
        // A run past its cap says nothing of the row: not "still answered".
        Log log = new Log();
        log.rows.add(row(4691, RANG - 153, 1, 8));
        log.readBackFails = 1;
        assertEquals(MissedMark.Result.MARKED, MissedMark.mark(log, RANG, ANSWERED, ENDED, RANG));
        assertEquals(Arrays.asList(MissedMark.REPORT_MARKED), log.reported);
    }

    @Test
    public void aReadBackThatNeverRunsIsSaidAsSuch() {
        Log log = new Log();
        log.rows.add(row(4691, RANG - 153, 1, 8));
        log.readBackFails = 2;
        assertEquals(MissedMark.Result.UNREAD, MissedMark.mark(log, RANG, ANSWERED, ENDED, RANG));
        assertEquals(1, log.updates.size());
        assertEquals(Arrays.asList(MissedMark.REPORT_UNREAD), log.reported);
    }

    @Test
    public void aReadBackThatShowsNoRowIsNotStillAnswered() {
        // `content` prints a refusal and exits 0 (AOSP cmds/content): a read
        // that holds no row says nothing of the mark (1.16's review round 2).
        Log log = new Log();
        log.rows.add(row(4691, RANG - 153, 1, 8));
        log.readBackRefused = 1;
        assertEquals(MissedMark.Result.MARKED, MissedMark.mark(log, RANG, ANSWERED, ENDED, RANG));
        Log twice = new Log();
        twice.rows.add(row(4691, RANG - 153, 1, 8));
        twice.readBackRefused = 2;
        assertEquals(MissedMark.Result.UNREAD, MissedMark.mark(twice, RANG, ANSWERED, ENDED, RANG));
        assertEquals(Arrays.asList(MissedMark.REPORT_UNREAD), twice.reported);
        assertTrue(twice.said.get(0), twice.said.get(0).endsWith("reading it back did not show it: (unread)"));
    }

    @Test
    public void aRefusalSaysWhatTheToolPrinted() {
        // `content` prints a provider's refusal and still exits 0 (AOSP
        // cmds/content): the only place its reason shows.
        Log log = new Log();
        log.takes = false;
        log.updatePrints = "Error while accessing provider:call_log\njava.lang.SecurityException: no\n";
        log.rows.add(row(4691, RANG - 153, 1, 8));
        assertEquals(MissedMark.Result.NOT_MARKED, MissedMark.mark(log, RANG, ANSWERED, ENDED, RANG));
        assertTrue(log.said.get(0), log.said.get(0).contains(
                "Error while accessing provider:call_log java.lang.SecurityException: no; read back: Row: 0 _id=4691"));
    }

    @Test
    public void aRefusedQueryIsUnreadNotNoRow() {
        // A provider refusing the shell: `content` says so on stderr and
        // exits 0, stdout empty (AOSP cmds/content). Until 1.16.1's review
        // that read as a log with no row.
        Log log = new Log() {
            @Override
            public String run(String[] command) {
                return "Error while accessing provider:call_log\njava.lang.SecurityException: no\n";
            }
        };
        assertEquals(MissedMark.Result.NOT_READ, MissedMark.mark(log, RANG, ANSWERED, ENDED, RANG));
        assertEquals(Arrays.asList(MissedMark.REPORT_NOT_READ), log.reported);
    }

    @Test
    public void noRowSaysWhatTheToolPrintedWhenNoneOfItWasARow() {
        // Read, and none of it the shape of a row: a provider that prints
        // its rows otherwise.
        Log log = new Log() {
            @Override
            public String run(String[] command) {
                return "Row: 0 id=4691 when=1796562227747\n";
            }
        };
        assertEquals(MissedMark.Result.NO_ROW, MissedMark.mark(log, RANG, ANSWERED, ENDED, RANG));
        assertTrue(log.said.get(0), log.said.get(0).endsWith(": Row: 0 id=4691 when=1796562227747"));
    }

    @Test
    public void onlyRowsOrNoResultAreAnAnswer() {
        assertEquals("No result found.\n", MissedMark.answer("No result found.\n"));
        assertEquals("Row: 0 _id=1\n", MissedMark.answer("Row: 0 _id=1\n"));
        assertNull(MissedMark.answer(""));
        assertNull(MissedMark.answer(null));
        assertNull(MissedMark.answer("Error while accessing provider:call_log"));
    }

    @Test
    public void whatTheToolPrintedIsShownOnOneShortLine() {
        assertEquals("(unread)", MissedMark.shown(null));
        assertEquals("a b c", MissedMark.shown(" a\n b\tc \n"));
        String longer = "x".repeat(MissedMark.PRINTED_MAX + 1);
        assertEquals("x".repeat(MissedMark.PRINTED_MAX) + "...", MissedMark.shown(longer));
        assertEquals("x".repeat(MissedMark.PRINTED_MAX), MissedMark.shown("x".repeat(MissedMark.PRINTED_MAX)));
    }
}
