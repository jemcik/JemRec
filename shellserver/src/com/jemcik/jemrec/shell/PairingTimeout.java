package com.jemcik.jemrec.shell;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Android's pairing timeout, turned off and put back for the app's Keep
 * JemRec paired (Wire.COMMAND_KEEP_PAIRED), and put back by the Custodian
 * when the app is uninstalled.
 *
 * Android forgets a debugging pairing some days after it was made: a key's
 * time is set when it pairs, and by connections signed in adb's older way
 * (USB, port 5555) - never by a Wireless debugging connection - and a key older than adb_allowed_connection_time
 * (7 days when nobody set it) is deleted at the next write of Android's key
 * list, which a computer's cable plugged in or out makes (AdbDebuggingManager,
 * android11-release and main, read 2026-11-15). The recorder runs on, but its
 * next start - after a restart, or an unplug on the Honor - is refused, and
 * JemRec must be paired again: on the Honor, 2026-11-15, every connection
 * after a 19:44 unplug was refused, and Android no longer listed JemRec's key
 * (when it went was not seen: the log had rolled over). 0 is what
 * Developer options' "Disable adb authorization timeout" writes, where a
 * phone shows it (not the Honor): no pairing is forgotten, a computer's
 * neither. On the Android 17 emulator the same day,
 * with the time cut to two minutes, JemRec's key went three seconds later -
 * one second after JemRec had connected - and at 0 it stayed.
 *
 * What it was before is kept in a file of this process's own (Paths), so it
 * can be put back when this process is the only one left to do it.
 *
 * A read of the setting that failed is unknown, never a value (Reads): until
 * 1.16.1, with Android restarting, the put-back read "cmd: Can't find
 * service: settings", took it for someone else's value, and deleted the
 * record - the timeout left off for good after the user had turned Keep
 * JemRec paired off. Plain Java, with the settings, the record's file and
 * the log passed in: tested off the phone (PairingTimeoutTest).
 */
final class PairingTimeout {

    private PairingTimeout() {
    }

    /** Off, what it was recorded first. True once it reads off. Each
     *  command has a thread of its own (LoopbackServer), and the app may send
     *  two at once - its screen's and a refresh's - so one at a time: a put
     *  back between this record and this write would take the record and
     *  leave the timeout off for good. */
    static synchronized boolean keep(Globals settings, File record, LogLines log) {
        String current = settings.read(Checks.PAIRING_TIMEOUT);
        if ("0".equals(current)) {
            log.info("pairing: the timeout is off already");
            return true;
        }
        String before = Checks.pairingTimeoutToRecord(current);
        if (before == null) {
            log.warn("pairing: could not read the timeout (" + (current == null ? "unread" : current) + ")");
            return false;
        }
        // The record first: an off without it could never be put back.
        if (!record(record, before, log)) {
            return false;
        }
        // A write whose read-back could not be read (Shield.putGlobal reads
        // twice) keeps its record: one that landed needs it, or nothing could
        // put the timeout back, and a record with the timeout not off is
        // only forgotten by the put-back, which finds it not off.
        switch (settings.put(Checks.PAIRING_TIMEOUT, "0")) {
            case DONE:
                log.info("pairing: timeout turned off, was " + before);
                return true;
            case REFUSED:
                log.info("pairing: could not turn the timeout off");
                forget(record, log);
                return false;
            default:
                log.warn("pairing: could not tell whether the timeout went off; its record kept");
                return false;
        }
    }

    /** What was recorded put back, while the timeout still reads off. True
     *  once nothing is left to put back. One at a time with keep(). */
    static synchronized boolean giveBack(Globals settings, File record, LogLines log) {
        if (!record.exists()) {
            log.info("pairing: nothing to put back");
            return true;
        }
        String recorded = recorded(record, log);
        if (recorded == null) {
            // Kept for a later try: unread is not empty.
            return false;
        }
        String current = settings.read(Checks.PAIRING_TIMEOUT);
        if (current == null) {
            // Kept for a later try: unread, it may be off still.
            log.warn("pairing: could not read the timeout to put it back");
            return false;
        }
        String value = Checks.pairingTimeoutToGiveBack(recorded, current);
        if (value == null) {
            forget(record, log);
            log.info("pairing: timeout left as it is (" + current + ", recorded " + recorded + ")");
            return true;
        }
        Globals.Written written = "null".equals(value) ? settings.delete(Checks.PAIRING_TIMEOUT)
                : settings.put(Checks.PAIRING_TIMEOUT, value);
        if (written == Globals.Written.DONE) {
            forget(record, log);
            log.info("pairing: timeout put back to " + value);
            return true;
        }
        // Kept for a later try either way: refused, or put back unseen - the
        // next try then finds it not off, and leaves it.
        log.warn(written == Globals.Written.REFUSED ? "pairing: could not put the timeout back"
                : "pairing: could not tell whether the timeout was put back; its record kept");
        return false;
    }

    private static boolean record(File record, String value, LogLines log) {
        try {
            Files.write(record.toPath(), value.getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (Throwable t) {
            log.warn("pairing: could not record the timeout: " + t.getMessage());
            return false;
        }
    }

    private static @Nullable String recorded(File record, LogLines log) {
        try {
            return new String(Files.readAllBytes(record.toPath()), StandardCharsets.UTF_8).trim();
        } catch (Throwable t) {
            log.warn("pairing: could not read the record: " + t.getMessage());
            return null;
        }
    }

    private static void forget(File record, LogLines log) {
        if (record.exists() && !record.delete()) {
            log.warn("pairing: could not remove the record");
        }
    }
}
