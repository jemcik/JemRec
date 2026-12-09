package com.jemcik.jemrec.shell;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A call the answering machine took and the user never did, marked missed
 * in the phone's own call log (issues #138 and #174, 1.16).
 *
 * WHY. Telecom logs every incoming call that was answered as INCOMING, and
 * only a call it logs as MISSED gets the dialer's missed-call notification
 * (AOSP CallLogManager.onCallStateChanged and logCall, read 2026-12-06). The
 * machine answers, so a caller who hung up during the greeting left an
 * answered call in the phone's history and no sign of it anywhere: no
 * notification, no LED, no badge. The dialer's own notification cannot be
 * had afterwards - Telecom asks the dialer for it with a protected broadcast
 * that only the system may send (AOSP core/res AndroidManifest,
 * BroadcastController) - but the call log can be put right: CallLogProvider
 * asks only for WRITE_CALL_LOG to update a row, and the shell holds it (AOSP
 * packages/Shell/AndroidManifest.xml).
 *
 * WHICH CALLS. Every call the machine took that the user neither took over
 * nor hung up themselves, message or not: Outcome.missedByUser(). So others
 * that answer for their user log it: Avaya's desk phones log an
 * auto-answered call the user never touched as missed, carrier voicemail
 * leaves a missed call, and Pixel's Take a Message files its calls among the
 * missed and declined. A call taken over - Talk to them, unmuting, a second
 * call answered - is the user's, one they hung up from "Taking a message"
 * they saw (as Telecom keeps a call the user turned down apart from a missed
 * one, REJECTED_TYPE), and a test call is the user's own: all stay answered.
 * So does a row of 0 s - a call gone within its first second: Telecom writes
 * every missed call with 0 s, and a marked row's length is what tells the
 * app it was the machine's (CallLogRows.answeredByMachine).
 *
 * WHICH ROW. Telecom dates a call by its creation (CallLogManager: the
 * creation time), which comes before the ring the machine hears by as long
 * as the call's filters take - a block list, a screening app - up to 5 s
 * (Timeouts.getCallScreeningTimeoutMillis, IncomingCallFilterGraph). It
 * writes the row once the call is over. So the row is incoming, dated from
 * [BEFORE_RING_MS] before the ring to [AFTER_RING_MS] after it, no longer
 * than the machine had the call, and written since the call rang
 * (last_modified, which the provider stamps at every write:
 * DbModifierWithNotification) - the first look can come before Telecom's
 * write, when only earlier calls' rows are there. The nearest the ring, if
 * more than one. Nothing else is changed: the update names the row by its
 * id and date, and only while it still says INCOMING, so running it twice
 * changes nothing.
 *
 * HOW. Android's own `content` tool, as the shell runs it, the way the
 * recorder runs cmd and dumpsys (Shell). Measured on the Android 17 AVD
 * (Google Phone) and the Android 12 AVD (AOSP Dialer), 2026-12-06: the row
 * became MISSED, its duration kept, both dialers listed it as missed, no
 * notification came at the update, and after a reboot both dialers posted
 * their own "Missed call" for it, as for any missed call nobody opened.
 *
 * Plain Java, tested in ../tests (MissedMarkTest); the caller runs the
 * commands (Effects).
 */
final class MissedMark {

    private MissedMark() {
    }

    /** CallLog.Calls.INCOMING_TYPE and MISSED_TYPE. */
    static final int INCOMING_TYPE = 1;
    static final int MISSED_TYPE = 3;

    /** How long before the ring the recorder heard the log's date may be:
     *  Telecom's filters, 5 s at most, and its making the call before them. */
    static final long BEFORE_RING_MS = 6_500L;
    /** And after it: the two clocks' noise. */
    static final long AFTER_RING_MS = 1_000L;
    /** What Telecom may count beyond the machine's own answer-to-end: its
     *  whole seconds of the call active, from a connect that follows the
     *  answer, to a disconnect the recorder confirms later still. */
    static final long DURATION_SLACK_MS = 2_000L;

    /** How long the row is waited for, and how often looked at: Telecom
     *  writes it once the call is over, on a thread of its own. */
    static final long WAIT_MS = 15_000L;
    static final long LOOK_EVERY_MS = 1_000L;
    /** One run of `content`, at most. */
    static final long RUN_CAP_MS = 5_000L;

    /** A row of the call log, as `content query` prints it. [written]: its
     *  last_modified, 0 where the provider keeps none. */
    static final class Row {
        final long id;
        final long date;
        final int type;
        final long seconds;
        final long written;

        Row(long id, long date, int type, long seconds, long written) {
            this.id = id;
            this.date = date;
            this.type = type;
            this.seconds = seconds;
            this.written = written;
        }

        @Override
        public String toString() {
            return "row " + id + " (dated " + date + ", type " + type + ", " + seconds + " s, written " + written + ")";
        }
    }

    private static final Pattern ROW = Pattern.compile(
            "Row: \\d+ _id=(\\d+), date=(\\d+), type=(\\d+), duration=(\\d+), last_modified=(\\d+|NULL)");

    /** The rows [printed] holds; none for "No result found.", for null
     *  (unread), or for anything else. */
    static List<Row> parse(@Nullable String printed) {
        List<Row> rows = new ArrayList<>();
        if (printed == null) {
            return rows;
        }
        Matcher m = ROW.matcher(printed);
        while (m.find()) {
            try {
                rows.add(new Row(Long.parseLong(m.group(1)), Long.parseLong(m.group(2)),
                        Integer.parseInt(m.group(3)), Long.parseLong(m.group(4)),
                        "NULL".equals(m.group(5)) ? 0L : Long.parseLong(m.group(5))));
            } catch (NumberFormatException e) {
                // Digits too many for a long: not a row of the log's.
            }
        }
        return rows;
    }

    /** Android's `content`, by its full path, not looked up on PATH, as
     *  every tool the recorder runs (Shell.CMD, CodeQL alert 69). A script
     *  that execs app_process (AOSP frameworks/base cmds/content), so a
     *  capped kill reaches the tool itself (Child). */
    static final String CONTENT = "/system/bin/content";

    /** The query for the rows a call that rang at [ringWall] can have, by
     *  their date (pick's window), oldest first. Bounded both ways: a ring
     *  stamped by a clock far behind would otherwise ask for every row
     *  since, and some 650 rows fill a pipe's 64 KiB (1.16.1's review). */
    static String[] query(long ringWall) {
        return new String[]{CONTENT, "query", "--uri", "content://call_log/calls",
                "--projection", "_id:date:type:duration:last_modified",
                "--where", "date>=" + from(ringWall) + " AND date<=" + (ringWall + AFTER_RING_MS), "--sort", "date"};
    }

    /**
     * [printed], a query's stdout, where it is an answer: rows, or "No
     * result found."; null - unread - for anything else. `content` exits 0
     * when it fails: Content.java's Command.execute() catches every
     * exception, prints "Error while accessing provider" and the trace on
     * stderr, and main() returns (AOSP frameworks/base cmds/content, main,
     * read 2026-12-07). So with the framework down, or a vendor refusing the
     * shell, stdout is empty and the exit 0 - which until 1.16.1's review
     * read as a call log with no row.
     */
    static @Nullable String answer(@Nullable String printed) {
        return printed != null && (printed.contains("Row: ") || printed.contains("No result found.")) ? printed : null;
    }

    /** The update of [row] to MISSED: that row, only while it still says
     *  INCOMING. */
    static String[] update(Row row) {
        return new String[]{CONTENT, "update", "--uri", "content://call_log/calls",
                "--bind", "type:i:" + MISSED_TYPE,
                "--where", "_id=" + row.id + " AND type=" + INCOMING_TYPE + " AND date=" + row.date};
    }

    /** Where the rows are looked for from: the earliest a row of a call
     *  that rang at [ringWall] can be dated. */
    static long from(long ringWall) {
        return ringWall - BEFORE_RING_MS;
    }

    /** Since when the row of a call that rang at [ringWall] can have been
     *  written: the ring, or the ring worked back from [wallAtEnd], the
     *  wall clock at the end, [ringToEndMs] after it - whichever is
     *  earlier, so a clock set back mid-call still finds it. [wallAtEnd] 0:
     *  unknown, the ring. */
    static long writtenFrom(long ringWall, long wallAtEnd, long ringToEndMs) {
        return wallAtEnd > 0 ? Math.min(ringWall, wallAtEnd - ringToEndMs) : ringWall;
    }

    /**
     * The row of the call that rang at [ringWall], was answered at
     * [answeredWall] and ended at [endedWall] (wall clock): incoming, dated
     * around the ring, no longer than the machine had it, and written at or
     * after [writtenFrom] (or by a provider that keeps no time) - the nearest
     * the ring if more than one. Null if none: not written yet, or not there.
     * [writtenFrom]: the ring, or earlier where the clock was set back
     * mid-call - Telecom stamps last_modified by the clock at its write, at
     * the call's end (DbModifierWithNotification.getTimeMillis), and a step
     * back larger than the call made its own row read as older than the ring
     * (1.16's review round 2).
     */
    static @Nullable Row pick(List<Row> rows, long ringWall, long answeredWall, long endedWall, long writtenFrom) {
        long longest = Math.max(0, endedWall - answeredWall) + DURATION_SLACK_MS;
        Row best = null;
        for (Row row : rows) {
            if (row.type != INCOMING_TYPE) {
                continue;
            }
            if (row.date < ringWall - BEFORE_RING_MS || row.date > ringWall + AFTER_RING_MS) {
                continue;
            }
            if (row.seconds * 1000L > longest) {
                continue;
            }
            if (row.written != 0 && row.written < writtenFrom) {
                continue;
            }
            if (best == null || Math.abs(row.date - ringWall) < Math.abs(best.date - ringWall)) {
                best = row;
            }
        }
        return best;
    }

    /** Whether [printed], a query's output, holds [row] at all, as it is or
     *  marked. */
    static boolean shows(@Nullable String printed, Row row) {
        if (printed == null) {
            return false;
        }
        for (Row r : parse(printed)) {
            if (r.id == row.id) {
                return true;
            }
        }
        return false;
    }

    /** Whether [rows] show [row] as missed now. */
    static boolean markedIn(List<Row> rows, Row row) {
        for (Row r : rows) {
            if (r.id == row.id && r.date == row.date && r.type == MISSED_TYPE) {
                return true;
            }
        }
        return false;
    }

    /** What marking does to the phone, and the time. */
    interface Effects {
        /** A query of the call log: what [command] printed on stdout; null
         *  - unknown - unless it exited 0 within RUN_CAP_MS (Shell.readLines,
         *  Reads). A refusal `content` prints with exit 0 goes to stderr
         *  (AOSP cmds/content): stdout then has no row. */
        @Nullable String read(String[] command);

        /** The update: what [command] printed, stdout and stderr together,
         *  for the log; null if it could not run, or overran RUN_CAP_MS.
         *  Whether it took is read back (read). */
        @Nullable String run(String[] command);

        void sleep(long ms);

        /** A monotonic clock, in ms, for the wait. */
        long now();

        void info(String line);

        void warn(String line);

        /** What came of it, in the words of the last call's report (Copy a
         *  report, CallReport): a refusal shows nowhere else off the phone. */
        void report(String line);
    }

    /** The report's words for each result. */
    static final String REPORT_MARKED = "the phone's call log: marked missed, as a call you did not take";
    static final String REPORT_NOT_MARKED = "the phone's call log: could not be marked missed; it still says answered";
    static final String REPORT_NO_ROW = "the phone's call log: no entry for this call within "
            + WAIT_MS / 1000 + " s, so it was not marked missed";
    static final String REPORT_UNREAD = "the phone's call log: asked to mark it missed, and reading it back "
            + "did not show the call";
    static final String REPORT_TOO_SHORT = "the phone's call log: left answered, as the call lasted under a second";
    static final String REPORT_NOT_READ = "the phone's call log: could not be read when the "
            + WAIT_MS / 1000 + " s were up, so it was not marked missed";

    /** How much of what `content` printed goes into a log line. */
    static final int PRINTED_MAX = 300;

    /** [printed], on one line and cut to PRINTED_MAX: for a log line. */
    static String shown(@Nullable String printed) {
        if (printed == null) {
            return "(unread)";
        }
        String line = printed.trim().replaceAll("\\s+", " ");
        return line.length() <= PRINTED_MAX ? line : line.substring(0, PRINTED_MAX) + "...";
    }

    enum Result {
        /** The row now says MISSED. */
        MARKED,
        /** The row was found, and still does not say MISSED. */
        NOT_MARKED,
        /** No row for the call within WAIT_MS. */
        NO_ROW,
        /** Updated, and reading the log back did not show the row, twice. */
        UNREAD,
        /** The row lasted 0 s, and is left answered (see WHICH CALLS). */
        TOO_SHORT,
        /** The call log could not be read at the last look within WAIT_MS -
         *  Android restarting, the provider refused the shell: no row is not
         *  the answer. */
        NOT_READ,
    }

    /**
     * Mark the call that rang at [ringWall], answered at [answeredWall] and
     * ended at [endedWall] missed: its row, written at or after [writtenFrom]
     * (pick), waited for, changed, and read back. Run off the call's own
     * threads: it waits.
     */
    static Result mark(Effects effects, long ringWall, long answeredWall, long endedWall, long writtenFrom) {
        long until = effects.now() + WAIT_MS;
        while (true) {
            String printed = answer(effects.read(query(ringWall)));
            List<Row> rows = parse(printed);
            Row row = pick(rows, ringWall, answeredWall, endedWall, writtenFrom);
            if (row != null && row.seconds == 0) {
                effects.info("missed: " + row + " lasted under a second; left answered");
                effects.report(REPORT_TOO_SHORT);
                return Result.TOO_SHORT;
            }
            if (row != null) {
                String updated = effects.run(update(row));
                // Read back, and once more if that read did not show the row:
                // a read that ran out its cap, a refusal `content` prints on
                // stderr with exit 0 (answer), or the row gone, says nothing
                // of whether it took (1.16's review round 2).
                String back = answer(effects.read(query(ringWall)));
                if (!shows(back, row)) {
                    effects.sleep(LOOK_EVERY_MS);
                    back = answer(effects.read(query(ringWall)));
                }
                if (!shows(back, row)) {
                    effects.warn("missed: " + row + " updated (" + shown(updated) + "); reading it back did not "
                            + "show it: " + shown(back));
                    effects.report(REPORT_UNREAD);
                    return Result.UNREAD;
                }
                if (markedIn(parse(back), row)) {
                    effects.info("missed: " + row + " marked missed; the ring was heard at " + ringWall
                            + " (" + (row.date - ringWall) + " ms)");
                    effects.report(REPORT_MARKED);
                    return Result.MARKED;
                }
                effects.warn("missed: " + row + " still does not say missed after its update: "
                        + shown(updated) + "; read back: " + shown(back));
                effects.report(REPORT_NOT_MARKED);
                return Result.NOT_MARKED;
            }
            if (effects.now() >= until && printed == null) {
                // The last look could not read the log: why is the read's
                // own line (Reads). No row is not what it said.
                effects.warn("missed: the call log could not be read for the call that rang at " + ringWall
                        + " within " + WAIT_MS / 1000 + " s; its row is left as it is");
                effects.report(REPORT_NOT_READ);
                return Result.NOT_READ;
            }
            if (effects.now() >= until) {
                // The log was read, and none of it read as the call's row:
                // none written, or a provider that prints its rows otherwise
                // (a refusal is unread, above - answer).
                effects.warn("missed: no call log row for the call that rang at " + ringWall + " after "
                        + WAIT_MS / 1000 + " s; " + rows.size() + " row(s) since " + from(ringWall) + ": "
                        + (rows.isEmpty() ? shown(printed) : rows.toString()));
                effects.report(REPORT_NO_ROW);
                return Result.NO_ROW;
            }
            effects.sleep(LOOK_EVERY_MS);
        }
    }
}
