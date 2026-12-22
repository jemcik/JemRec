package com.jemcik.jemrec.shell;

import com.genymobile.scrcpy.FakeContext;
import com.genymobile.scrcpy.util.Ln;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * The answering machine's greeting on this side: where it is kept, and the
 * user recording a new one.
 *
 * RECORDED HERE, NOT IN THE APP. The app holds no microphone permission and
 * says so in its permissions list; a call recorder that asks for the
 * microphone and does not use it is asking for trust it has not earned. This
 * process runs as the shell, which may record, so the user's "Record" opens the
 * microphone here, for as long as they hold it, and nowhere else.
 *
 * Raw 16-bit little-endian mono at 48 kHz throughout: the app trims and levels
 * a take (it can be tested there) and sends the result back as the greeting.
 * Both files are the shell's, 0600 under this process's umask.
 */
final class Greeting {

    static final File FILE = new File("/data/local/tmp/jemrec-greeting.pcm");
    static final File TAKE = new File("/data/local/tmp/jemrec-greeting-take.pcm");
    static final int RATE = GreetingPlayer.RATE;
    /** Thirty seconds, and a little room. */
    static final long MAX_MS = 30_000L;
    static final int MAX_BYTES = (int) (MAX_MS * RATE / 1000 * 2) + RATE;

    private Greeting() {
    }

    private static volatile @Nullable Thread recording;
    private static volatile boolean stopRequested;

    /** Start recording a take from the microphone, for up to MAX_MS; the
     *  reply to the app (Wire.take, Wire.takeDuringACall). Not
     *  during a call, and a call that comes up during it ends it, its file
     *  kept as far as it got - the app makes no greeting of it: never beside
     *  a call's own capture (SideCapture, 1.13.1; until then nothing kept a
     *  take from running beside a call). */
    static synchronized String startTake() {
        if (recording != null) {
            return Wire.take(false);
        }
        SideCapture side = new SideCapture("the greeting take");
        if (!Calls.claimSideCapture(side)) {
            Ln.i("greeting: no take during a call");
            return Wire.takeDuringACall();
        }
        stopRequested = false;
        Thread t = new Thread(() -> recordTake(side), "jemrec-greeting-take");
        t.setDaemon(true);
        recording = t;
        try {
            t.start();
        } catch (Throwable e) {
            // No thread to release it: released here, or the next call
            // waited its second on a take that never was.
            recording = null;
            side.released();
            Calls.releaseSideCapture(side);
            Ln.e("greeting: the take could not start", e);
            return Wire.take(false);
        }
        return Wire.take(true);
    }

    /** Stop the take; returns its length in bytes, 0 if there is none. */
    static long stopTake() {
        Thread t;
        synchronized (Greeting.class) {
            t = recording;
            stopRequested = true;
        }
        if (t != null) {
            try {
                t.join(3_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return TAKE.isFile() ? TAKE.length() : 0;
    }

    private static void recordTake(SideCapture side) {
        AudioRecord record = null;
        side.stopWith(() -> stopRequested = true);
        try (OutputStream out = new FileOutputStream(TAKE)) {
            if (side.ended()) {
                return;
            }
            AudioFormat format = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build();
            AudioRecord.Builder builder = new AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(8 * AudioRecord.getMinBufferSize(
                            RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT));
            if (Build.VERSION.SDK_INT >= 31) {
                builder.setContext(FakeContext.get());
            }
            record = builder.build();
            record.startRecording();
            Ln.i("greeting: recording a take");
            short[] samples = new short[RATE / 10];
            byte[] buf = new byte[samples.length * 2];
            long written = 0;
            long limit = MAX_MS * RATE / 1000 * 2;
            while (!stopRequested && written < limit) {
                int n = record.read(samples, 0, samples.length);
                if (n < 0) {
                    throw new IOException("AudioRecord.read returned " + n);
                }
                // The take's format is little-endian (Pcm).
                Pcm.toLittleEndian(samples, n, buf);
                out.write(buf, 0, n * 2);
                written += n * 2L;
            }
            Ln.i("greeting: take of " + written * 1000 / (RATE * 2) + " ms"
                    + (side.ended() ? ", ended for a call" : ""));
        } catch (Throwable t) {
            Ln.e("greeting: could not record a take", t);
        } finally {
            try {
                if (record != null) {
                    try {
                        record.stop();
                    } catch (Throwable ignored) {
                        // not started
                    }
                    record.release();
                }
            } finally {
                // Released, whatever release() did: a call's recording
                // waiting on it goes on now, before this takes the call lock
                // to leave - and a take that threw is no take for good.
                side.released();
                Calls.releaseSideCapture(side);
                synchronized (Greeting.class) {
                    recording = null;
                }
            }
        }
    }

    /** Replace the greeting with [length] bytes from [in]. */
    static void put(InputStream in, int length) throws IOException {
        if (length <= 0 || length > MAX_BYTES) {
            throw new IOException("implausible greeting length " + length);
        }
        File next = new File(FILE.getPath() + ".new");
        try (FileOutputStream out = new FileOutputStream(next)) {
            Wire.copy(in, out, length, new byte[64 * 1024]);
            // Written, synced, renamed, the name synced: a power cut leaves
            // the old greeting or the new one whole (Paths.syncNames).
            out.getFD().sync();
        } catch (IOException e) {
            // Nothing of one cut short is kept: it sat, up to MAX_BYTES of
            // it, until the next upload.
            next.delete();
            throw e;
        }
        if (!next.renameTo(FILE)) {
            throw new IOException("could not store the greeting");
        }
        Paths.syncNames();
        Ln.i("greeting: stored " + length + " bytes");
    }

    static boolean present() {
        return FILE.isFile() && FILE.length() > 0;
    }

    /** Which greeting is here now, for the app to compare with its own: the
     *  answer to 'Q', 'P' and 'D'. */
    static String reply() {
        return present() ? Wire.greeting(FILE.length(), Checks.sumOf(FILE)) : Wire.greeting(0, null);
    }

    static void delete() {
        FILE.delete();
        TAKE.delete();
    }
}
