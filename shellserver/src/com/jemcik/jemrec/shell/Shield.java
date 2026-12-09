package com.jemcik.jemrec.shell;

import com.genymobile.scrcpy.util.Ln;

/**
 * The off-Wi-Fi shield - USB debugging, kept on by this process - and the
 * heartbeat line in its log: see keepShieldUp. And the two global settings
 * this process writes, through Android's settings tool.
 */
final class Shield {

    private Shield() {
    }

    /**
     * Ten seconds. This bounds how long the shield can be down while adbd is
     * still alive - the case that matters, see keepShieldUp. Cheap: each check
     * is one tiny native `cmd` binary and a binder call, no wakelock, and a
     * plain sleep does not wake a sleeping phone, it just runs late. About a
     * minute of low-clock CPU a day, spread thin.
     */
    private static final long SHIELD_CHECK_INTERVAL_MS = 10 * 1000L;

    /** Every twelfth check - once every two minutes - a heartbeat line with
     *  both switches and the time. This log is the only durable record on this
     *  phone (logcat's main buffer rolls in about a minute), and the state of
     *  the two switches right up to whatever kills this process is the one
     *  thing every investigation so far had been missing. ~720 lines a day. */
    private static final int HEARTBEAT_EVERY = 12;

    /**
     * KEEP THE OFF-WI-FI SHIELD UP, FROM THE ONE PROCESS THAT NEEDS IT.
     *
     * This daemon dies when adbd restarts (the restart cgroup-kills adbd's
     * children), and adbd restarts on Wi-Fi loss unless USB debugging - the
     * global setting adb_enabled, no cable involved - is on to keep a transport
     * "enabled" in the framework's eyes. The app turns it on at setup and
     * re-arms it whenever it revives this daemon, and that was believed to be
     * enough. It is not: on this phone USB debugging switches ITSELF off some
     * time after being turned on with no cable attached (measured repeatedly),
     * and the app only looks again on a keep-alive tick or an open. A Wi-Fi
     * drop landing in that gap restarts adbd and kills this process. Measured:
     * a call recorded at 14:19, Wi-Fi off, adbd restarted at 14:21:07, every
     * call after that unrecorded - and adb_enabled read 1 again by the time
     * anyone looked, because the app had re-armed it afterwards.
     *
     * So this process minds its own shield. Shell can write the setting (the
     * custodian above writes adb_wifi_enabled the same way), this thread is
     * never frozen, and it checks every ten seconds - so the shield is down
     * for seconds at most while adbd is alive. It cannot help once adbd has
     * already restarted (this process is gone by then; the app's revive covers
     * that); what it does is stop a drop from ever finding the shield down.
     *
     * WHY THIS POLLS, WHEN A ContentObserver IS THE OBVIOUS ANSWER
     *
     * An observer on the two settings was built and does not work, and the
     * platform says exactly why. Since Android 12 the ContentService validates
     * every registration through ActivityManager's checkContentProviderAccess,
     * which looks the caller up by PID in its process table - and a process
     * started from a shell with app_process was never started by the
     * ActivityManager, so it has no record there. registerContentObserver
     * returns normally and registers nothing: `dumpsys content` showed the
     * observer tree without it, and logcat had the refusal, verbatim:
     *
     *   W/ContentService: Ignoring content changes for
     *     content://settings/global/adb_enabled from 2000: Failed to find PID 28158
     *
     * No permission, property or context changes that; it is a question of
     * whether the ActivityManager knows the process, and it does not. The app
     * could observe - it is a real app - but the app is frozen between calls
     * on this phone, which is the whole reason this daemon exists. So the
     * process that is always alive polls, and the one that could observe is
     * not always alive. Ten seconds it is.
     *
     * A read that fails is treated as unknown and skipped, not as "off": writing
     * on a transient hiccup would be harmless but noisy, and a wrong "off" costs
     * nothing more than one idempotent write ten seconds later. Until 1.16.1 a
     * read that failed came back as Android's error, which is not "1", and
     * was written over at every look while Android restarted (Reads).
     */
    static void keepShieldUp() {
        Ln.i("shield: minding adb_enabled every " + (SHIELD_CHECK_INTERVAL_MS / 1000)
                + "s, from " + new java.util.Date());
        int tick = 0;
        // Check FIRST, then sleep: the state at spawn is itself a data point.
        while (true) {
            boolean heartbeat = tick++ % HEARTBEAT_EVERY == 0;
            checkShield(heartbeat ? "heartbeat" : null);
            if (heartbeat) {
                Tracking.ensureTracking();
            }
            Shell.sleep(SHIELD_CHECK_INTERVAL_MS);
        }
    }

    /** One check: put adb_enabled back to 1 if it is anything else, logging
     *  the restore with its time. With a non-null why, also a heartbeat line
     *  with both switches; otherwise a quiet check stays quiet. */
    private static void checkShield(@Nullable String why) {
        try {
            String usb = readGlobal("adb_enabled");
            if (why != null) {
                // "unread", not "null": that is a setting never set.
                String wireless = readGlobal("adb_wifi_enabled");
                Ln.i("shield: " + why + " adb_enabled=" + (usb == null ? "unread" : usb) + " adb_wifi_enabled="
                        + (wireless == null ? "unread" : wireless) + " pings=" + LoopbackServer.pings.getAndSet(0)
                        + " sessions=" + LoopbackServer.sessions.get() + " at " + new java.util.Date());
            }
            if (Checks.usbDebuggingToPutBack(usb, DebuggingOff.switchingOff)) {
                Globals.Written on = putGlobal("adb_enabled", "1");
                // Stamped: WHEN the setting flips is the one thing nobody has
                // been able to see. Each of these is a data point about what
                // Honor does and when. Refused, the app's own write - it holds
                // the permission - is what puts it back (UsbDebuggingWatch).
                // Not read back, it is looked at again in ten seconds; how
                // the write itself went - its exit - is putGlobal's line.
                Ln.w("shield: adb_enabled was " + usb + " at " + new java.util.Date()
                        + (on == Globals.Written.DONE ? " - turned USB debugging back on"
                        : on == Globals.Written.REFUSED ? " - could not turn USB debugging back on"
                        : " - USB debugging back on not known: it could not be read back"));
            }
        } catch (Throwable t) {
            Ln.w("shield: could not check or restore adb_enabled: " + t.getMessage());
        }
    }

    /**
     * `settings put global name value`, read back. An OPPO, OnePlus or
     * realme phone with its Developer options switch off refuses the shell
     * this write (the app's ShellGrant; CallVault measured `settings put`
     * refused on a OnePlus 9, 2026-09-16), and the write's exit says
     * nothing - so the read-back decides, and what the phone said is
     * logged. Writing USB debugging off ends this process with adbd: no
     * read-back.
     */
    static Globals.Written putGlobal(String name, String value) {
        Child.Ran ran = Child.run(Shell.RUN_CAP_MS, Shell.CMD, "settings", "put", "global", name, value);
        Globals.Written written = readBack(name, value);
        if (written != Globals.Written.DONE) {
            Ln.w("settings: " + name + " to " + value + ": " + words(written, ran) + said(ran));
        }
        return written;
    }

    /** `settings delete global name`, read back: done if it now reads as
     *  never set ("null"), as on a phone where nobody ever set it. */
    static Globals.Written deleteGlobal(String name) {
        Child.Ran ran = Child.run(Shell.RUN_CAP_MS, Shell.CMD, "settings", "delete", "global", name);
        Globals.Written written = readBack(name, "null");
        if (written != Globals.Written.DONE) {
            Ln.w("settings: deleting " + name + ": " + words(written, ran) + said(ran));
        }
        return written;
    }

    /** What [name] reads after a write of [value]: read once more where the
     *  first read-back could not be read (Reads), as a framework that
     *  restarts fails one read and answers the next. */
    private static Globals.Written readBack(String name, String value) {
        String back = readGlobal(name);
        if (back == null) {
            Shell.sleep(READ_BACK_AGAIN_MS);
            back = readGlobal(name);
        }
        return back == null ? Globals.Written.UNREAD
                : value.equals(back) ? Globals.Written.DONE : Globals.Written.REFUSED;
    }

    /** The wait before a read-back that could not be read is read again. */
    private static final long READ_BACK_AGAIN_MS = 500L;

    /** How a write that was not done went: by its read-back, and, where
     *  that could not be read, by the write's own exit - a write that
     *  exited 20 with the framework gone was logged "written" (review round
     *  2). */
    private static String words(Globals.Written written, Child.Ran ran) {
        if (written != Globals.Written.UNREAD) {
            return "not set, it reads otherwise";
        }
        String write = ran.exit == null ? "not known to be written" : ran.exit == 0 ? "written" : "the write failed";
        return write + ", and it could not be read back";
    }

    /** What the write said, for its log line. */
    private static String said(Child.Ran ran) {
        if (ran.exit == null) {
            return " - the write " + ran.failure;
        }
        String said = Reads.said(ran.both());
        return said.isEmpty() ? "" : " - Android said " + said;
    }

    /** `cmd settings get global name`, trimmed: "null" for a setting never
     *  set; null - unknown - where it could not be read (Shell.read): until
     *  1.16.1 Android's error was read as the value. */
    static @Nullable String readGlobal(String name) {
        return Shell.read(Shell.CMD, "settings", "get", "global", name);
    }

    /** The global settings, through the three above: for the plain classes
     *  that decide on them (WirelessOff, PairingTimeout). */
    static final Globals GLOBALS = new Globals() {
        @Override
        public @Nullable String read(String name) {
            return readGlobal(name);
        }

        @Override
        public Written put(String name, String value) {
            return putGlobal(name, value);
        }

        @Override
        public Written delete(String name) {
            return deleteGlobal(name);
        }
    };
}
