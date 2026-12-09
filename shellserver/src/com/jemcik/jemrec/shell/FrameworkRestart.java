package com.jemcik.jemrec.shell;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * THE RECORDER AFTER ANDROID'S FRAMEWORK RESTARTS (1.16.1): what it does
 * once the framework it registered with has ended - in plain Java, so
 * daemon-tests holds the order and the wait (FrameworkRestartTest).
 * FrameworkWatch notices the end and does each step on the phone.
 *
 * WHY. When system_server ends - a crash, its watchdog, a "soft reboot" -
 * init starts zygote again, and with it audioserver, cameraserver, media,
 * netd and wificond (`onrestart restart`, AOSP system/core
 * rootdir/init.zygote64.rc). Not the recorder: started by the shell, not by
 * zygote, it runs on, and the app, back with the framework, finds it
 * answering and keeps it. But all it registered went with the system_server
 * that ended - the call watch with its TelephonyRegistry, the audio mode
 * listeners and the messenger watch with its AudioService - and nothing
 * registers them again. On the Android 12 and 17 emulators a call rang for 7
 * s after a restart, and the recorder logged nothing (2026-12-07, run
 * 20261207-200050).
 *
 * WHY A FRESH COPY. Registering again in place would mean resetting, by
 * reflection, each binder Android's managers cached against the process that
 * ended - TelephonyRegistryManager's sRegistry is set once and never reset
 * (AOSP frameworks/base), AudioManager's service, the fake ActivityThread's
 * managers - and one missed is a deaf watch again, unseen. A fresh process
 * caches nothing yet, and shell may run app_process, so the recorder starts
 * it itself, with no ADB: off Wi-Fi too, where the app's own start cannot
 * reach adbd. Ending instead, for the app's revive to start one, would leave
 * such a phone unrecorded until Wi-Fi came back.
 *
 * IN ORDER:
 * 1. The recording in progress, if any, closed for the app to collect,
 *    named as at its call's end by the answering machine's call as it
 *    stands; a message being taken - or one handed to this recorder and not
 *    settled as the end is noticed, read before anything else - handed to
 *    the fresh copy, which hangs its call up (Calls.endForRestart,
 *    Answering.cutMessageStart).
 * 2. Android's services waited for: every one a recorder's start uses
 *    (SERVICES, those there at its start), all there at once - one that
 *    went again counts - looked at every POLL_MS, as Shizuku's
 *    waitSystemService looks every second (RikkaApps/Shizuku,
 *    ShizukuService), for at most WAIT_CAP_MS.
 * 3. The fresh copy started, with the settings as they are now (Launch).
 * 4. This process ends; the copy's bind waits for the port it lets go
 *    (LoopbackServer.bind, six seconds). A fetch it cuts short - the
 *    restarted app collecting the recording closed in step 1 - is told
 *    from a finished one and fetched again from the copy (Wire.FETCH_LENGTH,
 *    the app's AudioStream.cutShort), so the end does not wait for it as
 *    QUIT does (review round 2).
 * Not back within the cap, or the copy not started: this process ends all
 * the same - deaf is worse than down (Main) - and the app's revive starts a
 * recorder once it can reach adbd.
 */
final class FrameworkRestart {

    private FrameworkRestart() {
    }

    /** What a recorder's start uses: the call watch (telephony.registry,
     *  phone), the audio mode and the messenger watch (audio), Telecom's
     *  list (telecom), and the reads and writes run through `cmd` (activity,
     *  package, appops, settings). Waited for are those of them there when
     *  this recorder started (FrameworkWatch.start): a build without one -
     *  no "phone" where nothing runs TeleService, a tablet without telephony
     *  - would otherwise hold the fresh recorder back for the whole cap, and
     *  then start none (review round 2). */
    static final List<String> SERVICES = List.of(
            "activity", "package", "appops", "settings", "telephony.registry", "audio", "telecom", "phone");

    /** Five minutes for Android to come back, as every wait here has a cap:
     *  a framework that is not back by then is not coming back by itself. */
    static final long WAIT_CAP_MS = 5 * 60_000L;
    static final long POLL_MS = 1_000L;

    /** What each step does on the phone (FrameworkWatch), and the clock. */
    interface Effects {
        /** Close the recording in progress, if any. */
        void endRecording();

        /** Whether [service] is registered with Android's service manager. */
        boolean present(String service);

        /** A monotonic clock, in ms. */
        long nowMs();

        void sleep(long ms) throws InterruptedException;

        /** Whether a message handed to this recorder is not settled yet
         *  (Answering.cutPending). Read as the end is noticed, before
         *  anything else: the main looper runs on through the framework's
         *  end and moves it - the hang-up's asks give up, the cap gives the
         *  mute back - while the steps wait half a minute (the review of
         *  round 4). */
        boolean cutPending();

        /** Start a fresh recorder, handing [cut] over with any message this
         *  one's machine was taking; whether it was. */
        boolean startSuccessor(boolean cut);

        /** End this process. */
        void exit(int status);
    }

    /** Which of [services] are not there now; empty when all are. */
    static List<String> missing(Effects effects, List<String> services) {
        List<String> out = new ArrayList<>();
        for (String service : services) {
            if (!effects.present(service)) {
                out.add(service);
            }
        }
        return out;
    }

    /** Waits until every one of [services] is there at once; whether that
     *  came within WAIT_CAP_MS. */
    static boolean servicesBack(Effects effects, List<String> services, LogLines log) throws InterruptedException {
        long start = effects.nowMs();
        List<String> gone = missing(effects, services);
        while (!gone.isEmpty()) {
            if (effects.nowMs() - start >= WAIT_CAP_MS) {
                log.warn("framework: " + String.join(", ", gone) + " not back within " + WAIT_CAP_MS / 1000 + " s");
                return false;
            }
            effects.sleep(POLL_MS);
            gone = missing(effects, services);
        }
        log.info("framework: Android's services back after " + (effects.nowMs() - start) + " ms");
        return true;
    }

    /**
     * The main looper ([loop]), run on through a throw that comes of the
     * framework's end, and ended by any other, as before (Main: deaf is
     * worse than down).
     *
     * WHY. Android's managers throw once the framework they reach has ended:
     * AudioManager's isMicrophoneMute and getMode give
     * RuntimeException(DeadSystemException) (rethrowFromSystemServer, AOSP
     * android12-release). The answering machine asks them from the main
     * looper - its mute watch every 500 ms, its 50 ms polls - and a throw
     * there left Looper.loop and took the process down before the steps
     * below had started a fresh recorder (review round 2, 2026-12-07). The
     * steps run on a thread of their own; the looper runs on beside them -
     * the watch report the app's self-test reads says whether it does
     * (Commands.looperResponds, SelfTest) - until they end the process.
     *
     * Looper.loop may be entered again after a throw left it: it logs that
     * it was, and runs the messages left (AOSP Looper.loop, mInLoop,
     * android12-release and main). Cockroach does the same for every throw
     * of an app's main thread (android-notes/Cockroach, Cockroach.java,
     * 2023-05-28); here only while [frameworkGone] says the framework has
     * ended - asked once a throw has come, so it may start the steps itself
     * when the throw came before the death notice.
     */
    static void loopThrough(Runnable loop, BooleanSupplier frameworkGone, LogLines log) {
        while (true) {
            try {
                loop.run();
                return;
            } catch (RuntimeException | Error t) {
                if (!frameworkGone.getAsBoolean()) {
                    throw t;
                }
                log.warn("framework: the main thread threw with Android's framework ended, and runs on: " + t);
            }
        }
    }

    /** How the framework's end was noticed: said in the log, as the steps
     *  begin from any of them. */
    enum Noticed {
        /** The binder driver's death notice (IBinder.linkToDeath). */
        DEATH_NOTICE("the death notice"),
        /** The binder already gone as the watch began. */
        GONE_AT_START("the watched binder gone at the start"),
        /** A throw on the main thread, and the watched binder not answering
         *  a ping: the throw came before the death notice. */
        PING("a throw, and the watched binder not answering a ping"),
        ;

        final String words;

        Noticed(String words) {
            this.words = words;
        }
    }

    /** Whether the framework has ended, asked after a throw: [ended] it was
     *  noticed already; [pingAnswered] the watched binder answered a ping,
     *  null where none is watched - then only a notice says it. */
    static boolean gone(boolean ended, @Nullable Boolean pingAnswered) {
        return ended || Boolean.FALSE.equals(pingAnswered);
    }

    /** The four steps, once the framework has ended; [services], those of
     *  SERVICES there at this recorder's start. */
    static void afterDeath(Effects effects, List<String> services, Noticed noticed, LogLines log) {
        boolean cut = effects.cutPending();
        log.info("framework: Android's framework ended under the recorder (" + noticed.words
                + "); a fresh recorder follows once it is back");
        effects.endRecording();
        boolean back;
        try {
            back = servicesBack(effects, services, log);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("framework: the wait for Android's services was interrupted");
            back = false;
        }
        if (back && effects.startSuccessor(cut)) {
            log.info("framework: a fresh recorder started; this one ends");
            effects.exit(0);
        } else {
            log.warn("framework: no fresh recorder started; this one ends, for the app's revive to start one");
            effects.exit(1);
        }
    }
}
