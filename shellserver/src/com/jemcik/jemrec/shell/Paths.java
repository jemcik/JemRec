package com.jemcik.jemrec.shell;

import com.genymobile.scrcpy.util.Ln;

import java.io.File;

/**
 * Where the recorder keeps its files, all in /data/local/tmp: shell's, not
 * the app's, so an uninstall leaves them (Custodian removes them), and each
 * name is one the app and the tools look for too.
 */
final class Paths {

    private Paths() {
    }

    static final String JAR_PATH = "/data/local/tmp/jemrec-capture.jar";
    static final String LOG_PATH = "/data/local/tmp/jemrec-capture.out";

    static final String REC_DIR = "/data/local/tmp";

    /**
     * A name given in REC_DIR put on the disk: the folder synced. A file's
     * own sync (Syncer) does not carry its new name - "an explicit fsync() on
     * a file descriptor for the directory is also needed" (fsync(2)), and f2fs,
     * Android's usual data file system, follows POSIX by default
     * (fsync_mode=posix, the kernel's f2fs documentation). Without it a power
     * cut after the hang-up could leave a message under its old name, saved as
     * an ordinary recording, greeting and all (review round 1 of 1.13.5;
     * inferred from the file system's design, not measured). A failure is
     * said, never thrown: the name stands, only not yet on the disk. Its time
     * is said too: on f2fs a folder's fsync is a checkpoint of the whole file
     * system (fs/f2fs/file.c need_do_checkpoint, android15-6.6), run here
     * under Calls.LOCK, which a next call's start waits on (review round 2).
     */
    static void syncNames() {
        java.io.FileDescriptor fd = null;
        long from = android.os.SystemClock.elapsedRealtime();
        try {
            // Read-only: Linux opens a folder so (O_DIRECTORY is not in
            // Android's public OsConstants).
            fd = android.system.Os.open(REC_DIR, android.system.OsConstants.O_RDONLY, 0);
            android.system.Os.fsync(fd);
            Ln.i("recording: the folder's names put on the disk in "
                    + (android.os.SystemClock.elapsedRealtime() - from) + " ms");
        } catch (android.system.ErrnoException | RuntimeException e) {
            Ln.w("recording: the folder's names could not be put on the disk: " + e);
        } finally {
            if (fd != null) {
                try {
                    android.system.Os.close(fd);
                } catch (android.system.ErrnoException ignored) {
                    // Synced or not, nothing more to do.
                }
            }
        }
    }
    static final String REC_PREFIX = "jemrec_rec_";
    static final String REC_SUFFIX = ".dat";

    /** Left while this process holds the microphone muted, so a restart in
     *  the middle of a message gives the microphone back. */
    static final File MUTE_MARKER = new File("/data/local/tmp/jemrec-muted");

    static final File REPORT_FILE = new File(REC_DIR, "jemrec-lastcall.txt");

    /** The last call not taken (NotTaken): when, then what was seen. */
    static final File NOT_TAKEN_FILE = new File(REC_DIR, "jemrec-nottaken.txt");

    /** Android's pairing timeout as it was before this process turned it
     *  off for the app's Keep JemRec paired (PairingTimeout): what is put
     *  back when the app asks, and when it is uninstalled. */
    static final File PAIRING_TIMEOUT = new File(REC_DIR, "jemrec-pairing-timeout");

    /** A rec-file name the app sent is only ever one of ours in REC_DIR. */
    static @Nullable File recFileFor(String name) {
        if (name == null || !name.startsWith(REC_PREFIX) || !name.endsWith(REC_SUFFIX)
                || name.contains("/") || name.contains("..")) {
            return null;
        }
        return new File(REC_DIR, name);
    }
}
