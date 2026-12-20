package com.jemcik.jemrec.shell;

import com.genymobile.scrcpy.FakeContext;
import com.genymobile.scrcpy.util.Ln;

import android.content.Context;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.telecom.TelecomManager;
import android.telephony.TelephonyCallback;
import android.telephony.TelephonyManager;

import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The phone's call state as this process hears it, fed to CallStates; and the
 * start of both watches, the phone's and the messenger apps'.
 */
final class CallWatch extends TelephonyCallback
        implements TelephonyCallback.CallStateListener {

    /**
     * Watch call state from HERE, so the app does not have to stay alive to.
     *
     * WHY THE APP CANNOT SIMPLY BE WOKEN BY A BROADCAST
     *
     * The obvious design is a manifest receiver for PHONE_STATE. On this phone
     * it does not work: Honor's iAware drops that broadcast to any app whose
     * process is not already running, measured twice, and "not already
     * running" is precisely the state a dormant app is in when a call arrives.
     * The first answer to that was a permanent foreground service in the app -
     * alive at all times so the broadcast has somewhere to land - with the
     * permanent notification Android requires for one.
     *
     * That was the heaviest tool reached for first. This process already runs
     * permanently, is invisible, and runs as shell - which holds
     * READ_PRIVILEGED_PHONE_STATE and can register for call state directly. So
     * the daemon watches the phone, and when a call starts it wakes the app's
     * recording service with `am start-foreground-service`: something shell is
     * allowed to do from anywhere, and not a broadcast, so nothing filters it.
     * The app then holds a foreground service, and shows a notification, for
     * exactly the length of the call.
     *
     * THE TOKEN
     *
     * Waking the service means exporting it, and an exported service that
     * starts recording phone calls must not be startable by any app on the
     * phone. The app generates a random token, hands it to this process in its
     * environment at launch, and refuses the intent without it. The environment
     * of a shell-uid process is readable only by shell and root.
     */
    static void startCallWatcher(String token) {
        if (token == null || token.isEmpty()) {
            Ln.w("callwatch: no token in the environment, not watching calls");
            Answering.callWatchDown();
            return;
        }
        try {
            Platform.bindTelephonyService();
            Context context = FakeContext.get();
            TelephonyManager telephony =
                    (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
            Platform.rebindTelephony(telephony, context);
            AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (Platform.rebindAudio(audio, context)) {
                Answering.muteReady = true;
            }
            Handler handler = new Handler(Looper.getMainLooper());
            Platform.mainHandler = handler;
            Platform.callAudio = audio;
            Platform.phone = telephony;
            TelecomManager telecomManager = (TelecomManager) context.getSystemService(Context.TELECOM_SERVICE);
            Platform.rebindTelecom(telecomManager, context);
            Platform.telecom = telecomManager;
            Answering.answerMachine = new AnswerMachine(new AnswerEffects(handler, audio, telecomManager, telephony));
            AnswerSettings settings = Answering.answerSettings;
            Answering.answerMachine.configure(settings.on, settings.maxMessageSeconds * 1000L);
            Ln.i("answer: " + (settings.on
                    ? "on, " + (settings.maxMessageSeconds == AnswerSettings.NO_LIMIT ? "no limit" : "up to " + settings.maxMessageSeconds + " s")
                        + ", route " + settings.route
                    : "off"));
            // A message cut by Android's framework restarting is muted again
            // and settled by the call states told (Answering.cutMessageStart);
            // otherwise a mute a predecessor left is given back, or kept for
            // its call's end.
            if (!Answering.cutMessageStart(handler)) {
                Answering.giveBackStaleMute();
            }
            // Into a field, never inline: the framework only holds it weakly.
            // See callWatch.
            CallWatch watch = new CallWatch(audio, handler);
            callWatch = watch;
            telephony.registerTelephonyCallback(watch.arrivals, watch);
            // At once: this runs on the main thread before its looper does,
            // and every state told is posted to it (Arrivals), so the looks
            // are set before the first state is handled - whose off-hook ends
            // them (review r10, N2).
            watch.states.startWatch();
            watching = true;
            Ln.i("callwatch: watching call state as uid " + android.os.Process.myUid());
        } catch (Throwable t) {
            Ln.e("callwatch: could not register for call state", t);
            Answering.callWatchDown();
        }
    }

    /**
     * THE CALL WATCH, HELD FOR THE LIFE OF THE PROCESS.
     *
     * The framework does not keep a TelephonyCallback alive. The binder stub it
     * registers refers to the callback through a WeakReference
     * (TelephonyCallback.IPhoneStateListenerStub), and once that is cleared
     * every call state change is dropped inside the stub - silently, before any
     * code here runs. This used to be registered inline with nothing else
     * referring to it, so the first garbage collection that found it unpinned
     * took it, and the daemon went deaf: answering pings, passing the
     * self-test, logging heartbeats, and never seeing another call. The
     * telephony registry still lists the listener, so nothing on the system
     * side shows it either.
     *
     * Reported as "only the first call is recorded" (Honor 90, MagicOS 9), and
     * measured on 2026-10-09. On an Android 15 emulator the daemon's first GC
     * came nine minutes after spawn, unprompted, and the next call was missed.
     * Forcing one with `kill -USR1` (ART answers it with a full GC) did the same
     * on an Honor running Android 17, with real calls. Held here, the watch
     * survived every forced GC and heard every call.
     */
    static @Nullable CallWatch callWatch;

    /**
     * WHAT THE CALL WATCH HAS HEARD, FOR THE APP'S SELF-TEST. See Wire.COMMAND_WATCH.
     *
     * A deaf watch is otherwise invisible: the daemon answers pings and the
     * self-test's live capture works, because neither involves the watch. These
     * let the app ask whether a call the phone logged ever reached it.
     */
    static volatile boolean watching;
    static final AtomicInteger callEvents = new AtomicInteger();
    static final AtomicInteger offHooks = new AtomicInteger();
    static volatile long lastCallEventAt;
    static volatile long lastOffHookAt;

    /** For Voip.configure from a session thread: set once the watcher starts. */
    private static @Nullable Handler voipHandler;
    private static @Nullable AudioManager voipAudio;

    private static final Voip.Listener VOIP_LISTENER = new Voip.Listener() {
        @Override
        public void onVoipCallStart(String app) {
            Calls.onAppCallStart(app);
        }

        @Override
        public void onVoipCallEnd() {
            Calls.onVoipCallEnd();
        }
    };

    /** Messenger calls: armed from the environment, if it names any apps. */
    static void startVoipWatcher(String token) {
        if (token == null || token.isEmpty()) {
            return;
        }
        voipHandler = new Handler(Looper.getMainLooper());
        voipAudio = (AudioManager) FakeContext.get().getSystemService(Context.AUDIO_SERVICE);
        configureVoip(Voip.parse(System.getenv(Launch.VOIP_ENV)));
    }

    static void configureVoip(Set<String> apps) {
        if (voipHandler == null || voipAudio == null) {
            Ln.w("voip: no watcher (no token), ignoring the app list");
            return;
        }
        Voip.configure(apps, voipHandler, voipAudio, VOIP_LISTENER);
    }

    private final AudioManager audio;
    /** What the events mean - see CallStates; this class only feeds it. */
    private final CallStates states;
    /** The executor it is registered with: Telecom looked at as each state
     *  arrives (Arrivals). */
    final Arrivals arrivals;

    boolean phoneCallUp() {
        return states.inCall();
    }

    boolean phoneCallRang() {
        return states.rang();
    }

    @Nullable Boolean appCallIncoming() {
        return states.appCallIncoming();
    }
    private final Runnable endCheck;
    private final Runnable simLook;

    CallWatch(AudioManager audio, Handler handler) {
        this.audio = audio;
        this.arrivals = new Arrivals(() -> {
            // Any call first: a phone call Telecom adds between the two asks
            // then reads as the phone's, not as an app's (review round 2 of
            // 1.13.3) - the add a ring races (CallStates.appsCall).
            Boolean anyCall = Platform.callInTelecom();
            return CallStates.telecomLook(Platform.phoneCallInTelecom(), anyCall);
        }, handler::post);
        this.states = new CallStates(new CallStates.Effects() {
            @Override
            public void callStarted(boolean incoming, boolean joined) {
                Calls.onCallStart(incoming, joined);
            }

            @Override
            public void callEnded() {
                Calls.onCallEnd();
            }

            @Override
            public void scheduleEndCheck(long delayMs) {
                handler.postDelayed(endCheck, delayMs);
            }

            @Override
            public void cancelEndCheck() {
                handler.removeCallbacks(endCheck);
            }

            @Override
            public boolean audioInCall() {
                return CallWatch.this.audioInCall();
            }

            @Override
            public boolean audioNormal() {
                try {
                    return audio.getMode() == AudioManager.MODE_NORMAL;
                } catch (Throwable t) {
                    // Unread, it ends nothing: an end is never begun on a guess.
                    return false;
                }
            }

            @Override
            public @Nullable Boolean phoneCallInTelecom() {
                return Platform.phoneCallInTelecom();
            }

            @Override
            public @Nullable Boolean callInTelecom() {
                return Platform.callInTelecom();
            }

            @Override
            public void stillRinging() {
                AnswerMachine machine = Answering.answerMachine;
                if (machine != null) {
                    machine.stillRinging();
                }
            }

            @Override
            public void callGoesOn() {
                // The answering machine stopped listening at that idle.
                AnswerMachine machine = Answering.answerMachine;
                if (machine != null) {
                    machine.callGoesOn();
                }
            }

            @Override
            public int simCallState() {
                return Platform.simCallState();
            }

            @Override
            public void scheduleSimLook(long delayMs) {
                handler.removeCallbacks(simLook);
                handler.postDelayed(simLook, delayMs);
            }

            @Override
            public void cancelSimLook() {
                handler.removeCallbacks(simLook);
            }

            @Override
            public void simIdle() {
                idleTold();
                Answering.callStateTold(CallDecisions.Told.IDLE);
            }

            @Override
            public void simOffHook() {
                // As a told off-hook (onCallStateChanged): the machine
                // first, a message handed over after the state is taken in.
                AnswerMachine machine = Answering.answerMachine;
                if (machine != null) {
                    machine.offHook(states.rang());
                }
                states.joinFoundOnSims();
                Answering.callStateTold(CallDecisions.Told.OFF_HOOK);
            }

            @Override
            public void log(String message) {
                Ln.i(message);
            }
        });
        this.endCheck = states::endCheck;
        this.simLook = states::simLook;
        // A phone call that ends into another app's call never gets its
        // idle; the audio mode changing says (CallStates.audioModeChanged).
        // AudioManager holds its listeners itself, unlike telephony.
        // The answering machine follows the mode Android applies by it too
        // (AnswerMachine.pathApplied).
        try {
            audio.addOnModeChangedListener(handler::post, mode -> {
                states.audioModeChanged();
                AnswerMachine machine = Answering.answerMachine;
                if (machine != null) {
                    machine.pathApplied(Checks.phoneCallPath(mode, Build.VERSION.SDK_INT));
                }
                // A mute kept for a call's end, given back once the mode
                // has left it.
                Answering.modeChanged(mode);
            });
            // The listener tells changes only (AOSP's registerModeDispatcher
            // sends none on registering), and a call ringing silently makes
            // none - only a ring that sounds, or one Do Not Disturb lets
            // through with a Bluetooth headset connected, sets a mode:
            // the machine would have no word on the first call, and would
            // start its greeting on the mode asked for. So the mode now, which,
            // with no call moving it, is the one applied too; a change since
            // comes after this on the same looper.
            handler.post(() -> {
                int mode = audio.getMode();
                AnswerMachine machine = Answering.answerMachine;
                if (machine != null) {
                    machine.pathApplied(Checks.phoneCallPath(mode, Build.VERSION.SDK_INT));
                }
                // A mute the start kept for a call that ended before the
                // listener was there: no change since, so none is told.
                Answering.modeChanged(mode);
            });
        } catch (Throwable t) {
            Ln.w("callwatch: no audio mode callback, so a phone call that ends into an app's call "
                    + "records on until that one ends, and the answering machine goes by the mode asked for: "
                    + t);
        }
    }

    @Override
    public void onCallStateChanged(int state) {
        // Before anything else, so the self-test sees every event that
        // arrived, whatever came of it.
        callEvents.incrementAndGet();
        lastCallEventAt = System.currentTimeMillis();
        AnswerMachine machine = Answering.answerMachine;
        int atArrival = arrivals.current();
        switch (state) {
            case TelephonyManager.CALL_STATE_RINGING:
                // Meet's ring is not the answering machine's either: it
                // could not play a greeting into an app's call.
                if (states.appsRinging(atArrival)) {
                    break;
                }
                states.ringing();
                if (machine != null) {
                    machine.ringing();
                }
                break;
            case TelephonyManager.CALL_STATE_OFFHOOK:
                offHooks.incrementAndGet();
                lastOffHookAt = System.currentTimeMillis();
                if (states.appsOffHook(atArrival)) {
                    break;
                }
                // First: the call start that follows asks whether this
                // machine answered it.
                if (machine != null) {
                    machine.offHook(states.rang());
                }
                states.offHook();
                break;
            case TelephonyManager.CALL_STATE_IDLE:
                idleTold();
                break;
            default:
                break;
        }
        // After the state is taken in, so the hang-up sees the call up.
        Answering.callStateTold(state == TelephonyManager.CALL_STATE_OFFHOOK ? CallDecisions.Told.OFF_HOOK
                : state == TelephonyManager.CALL_STATE_RINGING ? CallDecisions.Told.RINGING
                : CallDecisions.Told.IDLE);
    }

    /** An idle: told by telephony, or said by the SIMs for a call Telecom
     *  never took (CallStates.simLook) - one way for both. */
    private void idleTold() {
        AnswerMachine machine = Answering.answerMachine;
        if (machine != null) {
            machine.idleSignal();
        }
        states.idle();
    }

    /**
     * Whether telecom still holds the call's audio mode. This is the
     * reliable "is a call up" signal on this device; getCallState() is not.
     * Logged at each poll so a premature or late stop can be read straight
     * from the daemon log.
     */
    private boolean audioInCall() {
        int mode;
        try {
            mode = audio.getMode();
        } catch (Throwable t) {
            Ln.w("callwatch: could not read the audio mode; treating the call as over");
            return false;
        }
        boolean up = CallDecisions.callMode(mode);
        // Asked at an idle, at a first ring and at a change of mode: the
        // line says only what the mode is (review round 12).
        Ln.i("callwatch: audio mode=" + mode + (up ? " (in a call)" : " (no call)"));
        return up;
    }
}
