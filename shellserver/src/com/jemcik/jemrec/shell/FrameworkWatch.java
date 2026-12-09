package com.jemcik.jemrec.shell;

import com.genymobile.scrcpy.util.Ln;

import android.os.IBinder;
import android.os.RemoteException;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * FrameworkRestart on the phone: the end of Android's framework noticed, and
 * each of its steps done.
 *
 * NOTICED BY A DEATH LINK on the telephony.registry binder, which
 * system_server hosts (AOSP SystemServer adds it) and the call watch
 * registered with: the binder driver tells every process linked to a binder
 * when its process ends (IBinder.linkToDeath), on one of this process's
 * binder threads, which app_process starts. Linked once the call watch is
 * registered; a binder already gone by then is taken as the framework's end
 * at once. Not one there to link to - a start mid-restart, or a lookup the
 * platform refuses - leaves the recorder as before 1.16.1, said in its log.
 */
final class FrameworkWatch {

    private FrameworkWatch() {
    }

    /** The binder watched: in system_server, and what the call watch is
     *  registered with. */
    static final String WATCHED = "telephony.registry";

    /** How long the recording's close may take - its capture may be waiting
     *  on the audio server, which ends with the framework: then the steps go
     *  on, and the app takes the file as one whose recorder was lost, synced
     *  to its last few seconds (Syncer). */
    private static final long END_CAP_MS = 10_000L;

    /** Held for the life of the process, as the call watch is
     *  (CallWatch.callWatch): the link goes with this proxy. Its death
     *  recipients are held by its native data, which is freed when the proxy
     *  is collected (AOSP android_util_Binder.cpp, DeathRecipientList and
     *  BinderProxy_destroy, android12-release) - so the recipient needs no
     *  field of its own, the proxy does. */
    private static volatile @Nullable IBinder watched;
    private static final AtomicBoolean ENDED = new AtomicBoolean();

    /** Those of FrameworkRestart.SERVICES there at this recorder's start:
     *  what the steps wait for. */
    private static volatile List<String> expected = FrameworkRestart.SERVICES;

    /** Link to the framework's end; once, after the call watch registered. */
    static void start() {
        List<String> missing = FrameworkRestart.missing(EFFECTS, FrameworkRestart.SERVICES);
        if (!missing.isEmpty()) {
            List<String> there = new ArrayList<>(FrameworkRestart.SERVICES);
            there.removeAll(missing);
            expected = List.copyOf(there);
            Ln.w("framework: " + String.join(", ", missing) + " not registered at start; not waited for after a restart");
        }
        IBinder binder = service(WATCHED);
        if (binder == null) {
            Ln.w("framework: no " + WATCHED + " to watch: a restart of Android's framework will not be noticed");
            return;
        }
        watched = binder;
        try {
            binder.linkToDeath(() -> ended(FrameworkRestart.Noticed.DEATH_NOTICE), 0);
            Ln.i("framework: watching " + WATCHED + " for Android's framework to end");
        } catch (RemoteException e) {
            Ln.w("framework: " + WATCHED + " already gone; taken as Android's framework ended");
            ended(FrameworkRestart.Noticed.GONE_AT_START);
        }
    }

    /**
     * Whether Android's framework has ended, asked when the main thread
     * threw (FrameworkRestart.loopThrough): the steps begun, or the watched
     * binder not answering a ping - a transaction, so it is answered now,
     * where isBinderAlive waits for the death notice a binder thread brings.
     * Gone and not begun, the steps start here. Not watched: as before
     * 1.16.1, the throw ends the process.
     */
    static boolean frameworkGone() {
        IBinder binder = watched;
        boolean ended = ENDED.get();
        boolean gone = FrameworkRestart.gone(ended, (ended || binder == null) ? null : binder.pingBinder());
        if (gone) {
            ended(FrameworkRestart.Noticed.PING);
        }
        return gone;
    }

    /** The framework ended, as [noticed]: the steps on a thread of their
     *  own, once - a binder thread is not one to hold for minutes. */
    private static void ended(FrameworkRestart.Noticed noticed) {
        if (!ENDED.compareAndSet(false, true)) {
            return;
        }
        Thread steps = new Thread(() -> FrameworkRestart.afterDeath(EFFECTS, expected, noticed, Shell.LOG),
                "jemrec-framework");
        steps.setDaemon(true);
        steps.start();
    }

    /** A service by its name from Android's service manager, without
     *  waiting for it (checkService, where getService would wait); null if
     *  there is none, or it cannot be asked. */
    static @Nullable IBinder service(String name) {
        try {
            return (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("checkService", String.class).invoke(null, name);
        } catch (Throwable t) {
            return null;
        }
    }

    private static final FrameworkRestart.Effects EFFECTS = new FrameworkRestart.Effects() {
        @Override
        public void endRecording() {
            Thread end = new Thread(Calls::endForRestart, "jemrec-framework-end");
            end.setDaemon(true);
            end.start();
            try {
                end.join(END_CAP_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (end.isAlive()) {
                Ln.w("framework: the recording did not close within " + END_CAP_MS / 1000 + " s; going on");
            }
        }

        @Override
        public boolean present(String name) {
            IBinder binder = service(name);
            return binder != null && binder.isBinderAlive();
        }

        @Override
        public long nowMs() {
            return SystemClock.elapsedRealtime();
        }

        @Override
        public void sleep(long ms) throws InterruptedException {
            Thread.sleep(ms);
        }

        @Override
        public boolean cutPending() {
            return Answering.cutPending();
        }

        @Override
        public boolean startSuccessor(boolean cut) {
            Map<String, String> env = Launch.environment(Main.appToken, Calls.recordingMode, Voip.apps(),
                    Tracking.trackingOn, Answering.answerSettings, Quality.bitRate, CallForm.current);
            // A message the machine was taking, or one handed to this
            // recorder and not settled as its framework ended again.
            Launch.handOver(env, Calls.messageAtRestart || cut);
            // The jar this process runs, as app_process was pointed at it.
            String jar = System.getenv("CLASSPATH");
            env.put("CLASSPATH", jar == null || jar.isEmpty() ? Paths.JAR_PATH : jar);
            Child.Ran ran = Child.run(Shell.RUN_CAP_MS, env, "/system/bin/sh", "-c",
                    Launch.command(LoopbackServer.listenPort, Paths.LOG_PATH));
            if (ran.exit == null || ran.exit != 0) {
                Ln.w("framework: the fresh recorder could not be started: "
                        + (ran.exit == null ? ran.failure : "exit " + ran.exit + ", " + Reads.joined(ran.both())));
                return false;
            }
            return true;
        }

        @Override
        public void exit(int status) {
            System.exit(status);
        }
    };
}
